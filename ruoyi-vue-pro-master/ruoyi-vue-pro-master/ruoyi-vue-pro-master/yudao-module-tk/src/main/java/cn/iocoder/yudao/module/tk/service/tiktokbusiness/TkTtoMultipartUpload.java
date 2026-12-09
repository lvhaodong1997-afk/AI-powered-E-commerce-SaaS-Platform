package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkUploadSessionDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkUploadSessionMapper;
import cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.upload.TkOssObjectStorageService;
import com.aliyun.oss.ClientBuilderConfiguration;
import com.aliyun.oss.ClientException;
import com.aliyun.oss.HttpMethod;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.OSSException;
import com.aliyun.oss.common.auth.DefaultCredentialProvider;
import com.aliyun.oss.common.comm.SignVersion;
import com.aliyun.oss.model.*;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_UPLOAD_SESSION_INVALID;
import static cn.iocoder.yudao.module.tk.service.upload.TkUploadSessionAccessPolicy.TTO_MULTIPART;

@Service
@Slf4j
public class TkTtoMultipartUpload {
    private static final Pattern DIRECT_KEY = Pattern.compile("(?:^|.*/)business-publish/(tto-[0-9a-f]{32})\\.(mp4|mov|webm)$");
    private static final String REFERENCED = "TTO_REFERENCED";
    @Resource private TkUploadSessionMapper sessions;
    @Resource private TkTiktokBusinessAccountService accounts;
    @Resource private TkDataScopeService scope;
    @Resource private TkOssObjectStorageService storage;
    @Resource private TkTiktokBusinessApiClient tiktok;

    public Status create(long accountId, String fileName, long size) {
        TkUserScope user = scope.getCurrentScope();
        TkTiktokBusinessAccountDO account = accounts.getAuthorizedAccount(accountId);
        if (user.getUserId() == null || !user.hasTenantScope() || !user.getTenantId().equals(account.getTenantId())
                || account.getCompanyId() == null || account.getCompanyId() <= 0) throw exception(TK_UPLOAD_SESSION_INVALID);
        scope.validateWritable(account.getTenantId(), account.getCompanyId());
        if (!storage.isPublishEnabled()) throw invalid("尚未配置发布 OSS，不能上传本地视频");
        String mime;
        try {
            partCount(size);
            mime = TkTiktokBusinessOrganicPublishRules.normalizeBusinessMediaContentType(fileName, null);
            if (!mime.startsWith("video/")) throw new IllegalArgumentException("请选择 MP4、MOV 或 WebM 视频");
        } catch (IllegalArgumentException ex) {
            throw invalid(ex.getMessage());
        }
        String id = "tto-" + UUID.randomUUID().toString().replace("-", "");
        String prefix = StrUtil.removeSuffix(StrUtil.blankToDefault(storage.publishConfig().getUploadPathPrefix(), "tk"), "/");
        String key = prefix + "/" + account.getTenantId() + "/" + account.getCompanyId() + "/business-publish/"
                + id + "." + FileUtil.extName(fileName).toLowerCase(Locale.ROOT);
        TkOssObjectStorageService target = storage.publishStorage();
        target.validateOwnedKey(key, account.getTenantId(), account.getCompanyId());
        String url = TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(target.unsignedUrl(key),
                tiktok.getUrlPropertyDomain(), tiktok.getUrlPropertyOssOrigin());
        TkUploadSessionDO session = new TkUploadSessionDO().setUploadId(id).setCompanyId(account.getCompanyId())
                .setFileName(fileName).setFileSize(size).setContentType(mime).setStorageMode(TTO_MULTIPART)
                .setStorageUrl(url).setStatus("UPLOADING").setExpiresAt(LocalDateTime.now().plusHours(24));
        session.setTenantId(account.getTenantId());
        session.setCreator(user.getUserIdString());
        return withOss(session, (oss, objectKey) -> {
            ObjectMetadata meta = new ObjectMetadata();
            meta.setContentType(mime);
            meta.addUserMetadata("tk-upload-session", id);
            String bucket = storage.publishConfig().getBucket();
            session.setOssMultipartId(oss.initiateMultipartUpload(new InitiateMultipartUploadRequest(bucket, objectKey, meta)).getUploadId());
            try {
                sessions.insert(session);
            } catch (RuntimeException ex) {
                try { oss.abortMultipartUpload(new AbortMultipartUploadRequest(bucket, objectKey, session.getOssMultipartId())); }
                catch (RuntimeException abort) { log.warn("[ttoUpload][failed to abort unrecorded upload, id({})]", id); }
                throw ex;
            }
            return new Status(id, Collections.emptyList(), null);
        });
    }

    public String sign(String id, int part) {
        TkUploadSessionDO session = owned(sessions.selectByUploadId(id));
        if (!"UPLOADING".equals(session.getStatus())) throw exception(TK_UPLOAD_SESSION_INVALID);
        if (part < 1 || part > partCount(session.getFileSize())) throw invalid("分片编号无效");
        return withOss(session, (oss, key) -> {
            GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(storage.publishConfig().getBucket(), key, HttpMethod.PUT);
            request.addQueryParameter("uploadId", session.getOssMultipartId());
            request.addQueryParameter("partNumber", Integer.toString(part));
            // Blob PUT supplies this header through the browser, not through application code.
            request.addHeader("content-length", Long.toString(partSize(session.getFileSize(), part)));
            request.addAdditionalHeaderName("content-length");
            LocalDateTime deadline = LocalDateTime.now().plusMinutes(25);
            if (deadline.isAfter(session.getExpiresAt())) deadline = session.getExpiresAt();
            request.setExpiration(Date.from(deadline.atZone(ZoneId.systemDefault()).toInstant()));
            return oss.generatePresignedUrl(request).toExternalForm();
        });
    }

    @Transactional
    public Status status(String id) {
        return inspect(owned(sessions.selectByUploadIdForUpdate(id)), false);
    }

    @Transactional
    public Status complete(String id) {
        return inspect(owned(sessions.selectByUploadIdForUpdate(id)), true);
    }

    private Status inspect(TkUploadSessionDO session, boolean complete) {
        String id = session.getUploadId();
        if ("COMPLETED".equals(session.getStatus())) return new Status(id, Collections.emptyList(), session.getStorageUrl());
        if (!"UPLOADING".equals(session.getStatus())) throw exception(TK_UPLOAD_SESSION_INVALID);
        return withOss(session, (oss, key) -> {
            String bucket = storage.publishConfig().getBucket();
            List<PartSummary> parts = null;
            try {
                ListPartsRequest request = new ListPartsRequest(bucket, key, session.getOssMultipartId());
                request.setMaxParts(partCount(session.getFileSize()) + 1);
                PartListing list = oss.listParts(request);
                if (list.isTruncated()) throw invalid("分片数量超出预期，请取消后重新上传");
                parts = list.getParts();
            } catch (OSSException ex) {
                if (!"NoSuchUpload".equals(ex.getErrorCode())) throw ex;
                // A previous completion may have reached OSS before the response or DB commit was lost.
            }
            if (parts != null) {
                if (!complete) return new Status(id, parts.stream()
                        .filter(part -> validPart(session.getFileSize(), part)).map(PartSummary::getPartNumber)
                        .collect(Collectors.toList()), null);
                List<PartETag> tags;
                try { tags = verifyParts(session.getFileSize(), parts); }
                catch (IllegalArgumentException ex) { throw invalid(ex.getMessage()); }
                oss.completeMultipartUpload(new CompleteMultipartUploadRequest(bucket, key, session.getOssMultipartId(), tags));
            }
            ObjectMetadata actual = oss.getObjectMetadata(bucket, key);
            if (!id.equals(actual.getUserMetadata().get("tk-upload-session")) || actual.getContentLength() != session.getFileSize()
                    || !session.getContentType().equals(actual.getContentType())) throw invalid("OSS 视频元数据校验失败");
            requirePublicRead(session, actual.getETag());
            sessions.updateById(new TkUploadSessionDO().setId(session.getId()).setStatus("COMPLETED")
                    .setCompletedTime(LocalDateTime.now()));
            return new Status(id, Collections.emptyList(), session.getStorageUrl());
        });
    }

    @Transactional
    public boolean cancel(String id) {
        TkUploadSessionDO session = owned(sessions.selectByUploadIdForUpdate(id));
        if ("CANCELLED".equals(session.getStatus())) return true;
        if (!"UPLOADING".equals(session.getStatus())) return false;
        discard(session);
        sessions.updateById(new TkUploadSessionDO().setId(session.getId()).setStatus("CANCELLED")
                .setCancelledTime(LocalDateTime.now()));
        return true;
    }

    @Transactional
    public boolean expire(String id) {
        TkUploadSessionDO session = sessions.selectByUploadIdForUpdate(id);
        LocalDateTime now = LocalDateTime.now();
        if (session == null || !TTO_MULTIPART.equals(session.getStorageMode()) || session.getExpiresAt().isAfter(now)
                || !("UPLOADING".equals(session.getStatus()) || ("COMPLETED".equals(session.getStatus()) && session.getPurpose() == null))) return false;
        discard(session);
        return sessions.updateById(new TkUploadSessionDO().setId(session.getId()).setStatus("EXPIRED")) == 1;
    }

    private void discard(TkUploadSessionDO session) {
        withOss(session, (oss, key) -> {
            String bucket = storage.publishConfig().getBucket();
            try { oss.abortMultipartUpload(new AbortMultipartUploadRequest(bucket, key, session.getOssMultipartId())); }
            catch (OSSException ex) { if (!"NoSuchUpload".equals(ex.getErrorCode())) throw ex; }
            oss.deleteObject(bucket, key);
            return null;
        });
    }

    private TkUploadSessionDO owned(TkUploadSessionDO session) {
        TkUserScope user = scope.getCurrentScope();
        if (!owns(session, user, LocalDateTime.now())) throw exception(TK_UPLOAD_SESSION_INVALID);
        scope.validateWritable(session.getTenantId(), session.getCompanyId());
        return session;
    }

    @Transactional
    public void retainCompletedSource(String url, Long tenantId, Long companyId) {
        Matcher direct = DIRECT_KEY.matcher(URI.create(url).getPath());
        if (!direct.matches()) return;
        TkUploadSessionDO session = sessions.selectByUploadIdForUpdate(direct.group(1));
        if (!canPublish(session, scope.getCurrentScope(), tenantId, companyId, url)) {
            throw TkBusinessSubmissionService.missing();
        }
        if (!REFERENCED.equals(session.getPurpose())) {
            sessions.updateById(new TkUploadSessionDO().setId(session.getId()).setPurpose(REFERENCED));
        }
    }

    static boolean canPublish(TkUploadSessionDO session, TkUserScope user, Long tenantId, Long companyId, String url) {
        return sameOwner(session, user) && "COMPLETED".equals(session.getStatus())
                && Objects.equals(tenantId, session.getTenantId()) && Objects.equals(companyId, session.getCompanyId())
                && Objects.equals(url, session.getStorageUrl());
    }

    static boolean owns(TkUploadSessionDO session, TkUserScope user, LocalDateTime now) {
        return sameOwner(session, user) && session.getExpiresAt().isAfter(now);
    }

    private static boolean sameOwner(TkUploadSessionDO session, TkUserScope user) {
        return session != null && TTO_MULTIPART.equals(session.getStorageMode()) && user.hasTenantScope()
                && Objects.equals(user.getTenantId(), session.getTenantId()) && user.getUserId() != null
                && user.getUserIdString().equals(session.getCreator());
    }

    private <T> T withOss(TkUploadSessionDO session, BiFunction<OSS, String, T> action) {
        TkGenerationProperties.Oss config = storage.publishConfig();
        TkOssObjectStorageService destination = storage.storageForUrl(session.getStorageUrl());
        if (!storage.isPublishEnabled() || !config.getBucket().equals(destination.bucket())) throw invalid("发布 OSS 配置已变更，请重新选择视频");
        String key = destination.requireOwnedObjectKey(session.getStorageUrl(), session.getTenantId(), session.getCompanyId());
        if (!key.endsWith("/business-publish/" + session.getUploadId() + "." + FileUtil.extName(session.getFileName()).toLowerCase(Locale.ROOT)))
            throw exception(TK_UPLOAD_SESSION_INVALID);
        ClientBuilderConfiguration client = new ClientBuilderConfiguration();
        client.setSignatureVersion(SignVersion.V4);
        client.setConnectionTimeout(5000);
        client.setSocketTimeout(10000);
        // Do not replay mutations automatically after an ambiguous provider response.
        client.setMaxErrorRetry(0);
        String endpoint = StrUtil.removePrefix(config.getEndpoint(), "https://");
        endpoint = StrUtil.removePrefix(endpoint, config.getBucket() + ".").replace("-internal.aliyuncs.com", ".aliyuncs.com");
        endpoint = "https://" + endpoint;
        OSS oss = OSSClientBuilder.create().endpoint(endpoint).region(signingRegion(config.getRegion())).clientConfiguration(client)
                .credentialsProvider(new DefaultCredentialProvider(config.getAccessKeyId(), config.getAccessKeySecret())).build();
        try { return action.apply(oss, key); }
        catch (OSSException ex) {
            log.warn("[ttoUpload][OSS request failed, id({}), code({}), requestId({})]", session.getUploadId(), ex.getErrorCode(), ex.getRequestId());
            throw invalid("OSS 上传服务暂不可用，请重试");
        } catch (ClientException ex) {
            log.warn("[ttoUpload][OSS connection failed, id({})]", session.getUploadId());
            throw invalid("OSS 连接失败，请重试");
        } finally { oss.shutdown(); }
    }

    static String signingRegion(String configuredRegion) {
        return StrUtil.removePrefix(configuredRegion, "oss-");
    }

    private static void requirePublicRead(TkUploadSessionDO session, String etag) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(session.getStorageUrl()).toURL().openConnection();
            connection.setRequestMethod("HEAD");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            if (connection.getResponseCode() == 200 && connection.getContentLengthLong() == session.getFileSize()
                    && session.getContentType().equals(connection.getContentType()) && etag != null
                    && etag.equalsIgnoreCase(StrUtil.unWrap(connection.getHeaderField("ETag"), '"'))) return;
        } catch (IOException ignored) {
        } finally { if (connection != null) connection.disconnect(); }
        throw invalid("发布域名暂时无法读取该视频，请重试");
    }

    static int partCount(long size) {
        if (size < 1 || size > TkBusinessVideoParts.LIMIT) throw new IllegalArgumentException("请选择不超过 500 MB 的视频");
        return (int) ((size + TkBusinessVideoParts.CHUNK - 1) / TkBusinessVideoParts.CHUNK);
    }

    private static long partSize(long size, int part) {
        return Math.min(TkBusinessVideoParts.CHUNK, size - (part - 1L) * TkBusinessVideoParts.CHUNK);
    }

    private static boolean validPart(long size, PartSummary part) {
        int number = part.getPartNumber();
        return number > 0 && number <= partCount(size) && part.getSize() == partSize(size, number) && StrUtil.isNotBlank(part.getETag());
    }

    static List<PartETag> verifyParts(long size, List<PartSummary> parts) {
        Map<Integer, PartETag> ordered = new TreeMap<>();
        for (PartSummary part : parts) {
            if (!validPart(size, part) || ordered.put(part.getPartNumber(), new PartETag(part.getPartNumber(), part.getETag())) != null)
                throw new IllegalArgumentException("OSS 分片信息与文件大小不匹配，请重试");
        }
        if (ordered.size() != partCount(size)) throw new IllegalArgumentException("视频分片尚未全部上传，请重试");
        return new ArrayList<>(ordered.values());
    }

    private static RuntimeException invalid(String message) { return exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, message); }

    @Value
    public static class Status {
        String id;
        List<Integer> uploadedParts;
        String url;
    }
}
