package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAccountPageReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAccountRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterMediaUploadRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterPublishReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterPublishRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterReadyVideoRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterTtoPrerequisiteVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkGenerationTaskDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessPublishDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkGenerationTaskMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAccountMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessPublishMapper;
import cn.iocoder.yudao.module.tk.enums.TkGenerationStatusEnum;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmAccountService;
import cn.iocoder.yudao.module.tk.service.upload.TkOssObjectStorageService;
import cn.iocoder.yudao.module.tk.service.upload.TkPublishFilePreparationService;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_CENTER_API_FAILED;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_PUBLISH_NOT_EXISTS;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID;

@Service
@Validated
@Slf4j
public class TkTiktokBusinessCenterServiceImpl implements TkTiktokBusinessCenterService {

    static final String[] PROFILE_FIELDS = {
            "display_name", "username", "profile_image", "profile_deep_link", "bio_description",
            "is_verified", "is_business_account", "has_advanced_access", "following_count",
            "followers_count", "total_likes", "videos_count"
    };
    static final String[] INSIGHT_FIELDS = {
            "display_name", "username", "followers_count", "video_views", "unique_video_views",
            "profile_views", "likes", "comments", "shares", "phone_number_clicks", "lead_submissions",
            "app_download_clicks", "bio_link_clicks", "email_clicks", "address_clicks", "daily_total_followers"
    };
    static final String[] VIDEO_LIST_FIELDS = {
            "item_id", "media_type", "thumbnail_url", "share_url", "embed_url", "caption", "video_duration",
            "likes", "comments", "shares", "favorites", "create_time", "video_views", "reach"
    };

    @Resource
    private TkTiktokBusinessAccountService accountService;
    @Resource
    private TkTiktokBusinessAccountMapper accountMapper;
    @Resource
    private TkTiktokBusinessTokenService tokenService;
    @Resource
    private TkTiktokBusinessApiClient apiClient;
    @Resource
    private TkTiktokOneJoinedCampaigns joinedCampaigns;
    @Resource
    private TkTiktokBusinessPublishMapper publishMapper;
    @Resource
    private TkGenerationTaskMapper generationTaskMapper;
    @Resource
    private TkDataScopeService dataScopeService;
    @Resource
    private TkOssObjectStorageService ossObjectStorageService;
    @Resource
    private TkTtoMultipartUpload ttoMultipartUpload;
    @Resource
    private TkPublishFilePreparationService publishFilePreparationService;
    @Resource
    private TkTiktokTtoTcmAccountService tcmAccountService;

    @Override
    public Map<String, Object> getProfile(Long businessAccountId) {
        AccountContext ctx = open(businessAccountId);
        Map<String, Object> result = getProfile(ctx);
        tryRefreshAccountProfile(ctx.account, officialData(result));
        return result;
    }

    Map<String, Object> getProfile(AccountContext ctx) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("business_id", ctx.openId);
        query.put("fields", JsonUtils.toJsonString(PROFILE_FIELDS));
        return requireOfficialOk(apiClient.getBusiness(ctx.accessToken, query));
    }

    @Override
    public Map<String, Object> getInsights(Long businessAccountId, String startDate, String endDate) {
        AccountContext ctx = open(businessAccountId);
        return getInsights(ctx, startDate, endDate);
    }

    Map<String, Object> getInsights(AccountContext ctx, String startDate, String endDate) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("business_id", ctx.openId);
        query.put("fields", JsonUtils.toJsonString(INSIGHT_FIELDS));
        if (StrUtil.isNotBlank(startDate)) {
            query.put("start_date", startDate);
        }
        if (StrUtil.isNotBlank(endDate)) {
            query.put("end_date", endDate);
        }
        return requireOfficialOk(apiClient.getBusiness(ctx.accessToken, query));
    }

    @Override
    public Map<String, Object> getTokenInfo(Long businessAccountId) {
        AccountContext ctx = open(businessAccountId);
        return requireOfficialOk(apiClient.getTokenInfo(ctx.accessToken));
    }

    @Override
    public List<TkTiktokBusinessCenterReadyVideoRespVO> listReadyVideos() {
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<TkGenerationTaskDO> wrapper =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
        wrapper.eq(TkGenerationTaskDO::getStatus, TkGenerationStatusEnum.SUCCESS)
                .isNotNull(TkGenerationTaskDO::getOutputUrl)
                .ne(TkGenerationTaskDO::getOutputUrl, "");
        if (!dataScopeService.getCurrentScope().isGlobalPlatformView()) {
            wrapper.eq(TkGenerationTaskDO::getTenantId, dataScopeService.getCurrentScope().getTenantId());
        }
        wrapper.orderByDesc(TkGenerationTaskDO::getId).last("LIMIT 50");
        List<TkGenerationTaskDO> tasks = generationTaskMapper.selectList(wrapper);
        List<TkTiktokBusinessCenterReadyVideoRespVO> list = new ArrayList<>();
        for (TkGenerationTaskDO task : tasks) {
            TkTiktokBusinessCenterReadyVideoRespVO vo = new TkTiktokBusinessCenterReadyVideoRespVO();
            vo.setGenerationTaskId(task.getId());
            vo.setTitle(StrUtil.blankToDefault(task.getTitle(), task.getScriptTitle()));
            vo.setOutputUrl(task.getOutputUrl());
            vo.setCreateTime(task.getCreateTime());
            try {
                vo.setPublicUrl(TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(
                        task.getOutputUrl(), apiClient.getUrlPropertyDomain(), apiClient.getUrlPropertyOssOrigin()));
            } catch (IllegalArgumentException ex) {
                // Do not copy 50 videos while listing; mark owned material-bucket cuts selectable
                // and copy/re-upload to the publish bucket at publish time.
                if (canPrepareToPublishBucket(task.getOutputUrl())) {
                    vo.setPublicUrl(task.getOutputUrl());
                    vo.setUrlReadyReason("发布时将拷贝到已验证域名 https://tkpublish.fnn.net.cn/");
                } else {
                    vo.setUrlReadyReason(ex.getMessage());
                }
            }
            list.add(vo);
        }
        return list;
    }

    @Override
    public TkTiktokBusinessCenterMediaUploadRespVO uploadMedia(MultipartFile file) {
        TkUserScope scope = dataScopeService.getCurrentScope();
        return uploadScopedMedia(file, scope.getTenantId(), dataScopeService.getWritableCompanyId(null));
    }

    public TkTiktokBusinessCenterMediaUploadRespVO uploadScopedMedia(MultipartFile file, Long tenantId, Long companyId) {
        return uploadScopedMedia(file, tenantId, companyId, UUID.randomUUID().toString());
    }

    TkTiktokBusinessCenterMediaUploadRespVO uploadScopedMedia(MultipartFile file, Long tenantId, Long companyId, String objectId) {
        if (!objectId.matches("[0-9a-f-]{32,36}")) throw new IllegalArgumentException("Invalid upload object ID");
        if (file == null || file.isEmpty()) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "请选择要上传的文件");
        }
        if (tenantId == null || companyId == null) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "当前账号缺少租户或公司范围，无法上传到发布桶");
        }
        if (!ossObjectStorageService.isPublishEnabled()) {
            throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID,
                    "尚未配置已验证发布 OSS（https://tkpublish.fnn.net.cn/，bucket tk-video-create）");
        }
        TkOssObjectStorageService target = ossObjectStorageService.publishStorage();
        if (!target.isConfigured()) {
            throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID,
                    "尚未配置已验证发布 OSS（https://tkpublish.fnn.net.cn/，bucket tk-video-create）");
        }
        String fileName = StrUtil.blankToDefault(file.getOriginalFilename(), "media");
        String mime;
        try {
            mime = TkTiktokBusinessOrganicPublishRules.normalizeBusinessMediaContentType(fileName, file.getContentType());
        } catch (IllegalArgumentException ex) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, ex.getMessage());
        }
        boolean image = mime.startsWith("image/");
        long maxBytes = image ? 20_000_000L : TkBusinessVideoParts.LIMIT;
        if (file.getSize() > maxBytes) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID,
                    image ? "请选择不超过 20MB 的图片" : "请选择不超过 1GB 的视频");
        }
        String ext = FileUtil.extName(fileName).toLowerCase(Locale.ROOT);
        String prefix = StrUtil.removeSuffix(StrUtil.blankToDefault(
                ossObjectStorageService.publishConfig().getUploadPathPrefix(), "tk"), "/");
        String key = prefix + "/" + tenantId + "/" + companyId
                + "/business-publish/" + objectId + "." + ext;
        target.validateOwnedKey(key, tenantId, companyId);
        Path temp = null;
        boolean uploaded = false;
        try {
            temp = Files.createTempFile("tk-business-publish-", "." + ext);
            try (InputStream input = file.getInputStream(); OutputStream output = Files.newOutputStream(temp)) {
                if (TkOssObjectStorageService.copyBounded(input, output, maxBytes) != file.getSize()) {
                    throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "文件大小与上传信息不一致");
                }
            }
            target.uploadFile(key, temp, maxBytes, mime,
                    TkTiktokBusinessOrganicPublishRules.BUSINESS_PUBLISH_CONTENT_TYPES);
            uploaded = true;
            String publicUrl = TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(
                    target.unsignedUrl(key), apiClient.getUrlPropertyDomain(), apiClient.getUrlPropertyOssOrigin());
            TkTiktokBusinessCenterMediaUploadRespVO resp = new TkTiktokBusinessCenterMediaUploadRespVO();
            resp.setOriginalUrl(publicUrl);
            resp.setUrl(publicUrl);
            return resp;
        } catch (ServiceException ex) {
            if (uploaded) {
                try { target.deleteObject(key); } catch (RuntimeException ignored) { }
            }
            throw ex;
        } catch (IllegalArgumentException ex) {
            if (uploaded) {
                try { target.deleteObject(key); } catch (RuntimeException ignored) { }
            }
            throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID, ex.getMessage());
        } catch (Exception ex) {
            if (uploaded) {
                try { target.deleteObject(key); } catch (RuntimeException cleanup) { ex.addSuppressed(cleanup); }
            }
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "上传失败：" + ex.getMessage());
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
            }
        }
    }

    @Override
    public TkTiktokBusinessCenterPublishRespVO publish(TkTiktokBusinessCenterPublishReqVO reqVO) {
        AccountContext ctx = open(reqVO.getBusinessAccountId());
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        String mediaType = StrUtil.blankToDefault(reqVO.getMediaType(), "VIDEO").trim().toUpperCase(Locale.ROOT);
        boolean draft = Boolean.TRUE.equals(reqVO.getDraft());
        String caption = TkTiktokBusinessOrganicPublishRules.mergeCaption(reqVO.getCaption(), reqVO.getHashtags());
        try {
            boolean photo = "PHOTO".equals(mediaType);
            boolean video = "VIDEO".equals(mediaType);
            if (!draft && Boolean.TRUE.equals(reqVO.getValidatePostSettings()) && (photo || video)) {
                Map<?, ?> settings = Collections.emptyMap();
                if ((photo && StrUtil.isNotBlank(reqVO.getPrivacyLevel()))
                        || Boolean.FALSE.equals(reqVO.getDisableComment())
                        || (video && (Boolean.FALSE.equals(reqVO.getDisableDuet()) || Boolean.FALSE.equals(reqVO.getDisableStitch())))) {
                    Object data = officialData(getVideoSettings(ctx));
                    if (data instanceof Map) {
                        settings = (Map<?, ?>) data;
                    }
                }
                TkTiktokBusinessOrganicPublishRules.validateCenterPostSettings(mediaType, reqVO.getPrivacyLevel(),
                        reqVO.getDisableComment(), reqVO.getDisableDuet(), reqVO.getDisableStitch(), settings);
            }
            JsonNode official;
            List<String> mediaUrls = new ArrayList<>();
            if (photo) {
                List<String> images = resolvePhotoUrls(reqVO);
                Map<String, Object> body = TkTiktokBusinessOrganicPublishRules.photoPublishBody(
                        ctx.openId, images, reqVO.getPhotoCoverIndex(), reqVO.getTitle(), caption, draft,
                        reqVO.getLocationId(), reqVO.getLocationName(), reqVO.getPrivacyLevel(),
                        reqVO.getDisableComment(), reqVO.getAutoAddMusic());
                official = apiClient.publishPhoto(ctx.accessToken, body);
                mediaUrls.addAll(images);
            } else if (video) {
                String videoUrl = resolveVideoUrl(reqVO);
                String thumb = StrUtil.isBlank(reqVO.getCustomThumbnailUrl()) ? null
                        : ensureVerifiedPublishUrl(reqVO.getCustomThumbnailUrl(), currentTenantId(), currentCompanyId());
                Map<String, Object> body = TkTiktokBusinessOrganicPublishRules.videoPublishBody(
                        ctx.openId, videoUrl, caption, draft, reqVO.getLocationId(), reqVO.getLocationName(),
                        reqVO.getDisableComment(), reqVO.getDisableDuet(), reqVO.getDisableStitch(),
                        reqVO.getIsAiGenerated(), reqVO.getThumbnailOffset(), thumb);
                official = apiClient.publishOrganicVideo(ctx.accessToken, body);
                mediaUrls.add(videoUrl);
            } else {
                throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "mediaType 只能是 VIDEO 或 PHOTO");
            }
            Map<String, Object> result = requireOfficialOk(official);
            String shareId = firstDataText(result, "share_id", "publish_id");
            TkTiktokBusinessPublishDO record = TkTiktokBusinessPublishDO.builder()
                    .companyId(ctx.account.getCompanyId())
                    .businessAccountId(ctx.account.getId())
                    .openId(ctx.openId)
                    .mediaType(mediaType)
                    .draftFlag(draft)
                    .caption(caption)
                    .mediaUrls(JsonUtils.toJsonString(mediaUrls))
                    .shareId(shareId)
                    .officialStatus("SUBMITTED")
                    .officialMessage(stringValue(result.get("message")))
                    .officialPayload(JsonUtils.toJsonString(result))
                    .build();
            record.setTenantId(ctx.account.getTenantId());
            publishMapper.insert(record);
            return toPublishResp(record, officialData(result));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            if (ex.getMessage() != null && ex.getMessage().contains("已验证")) {
                throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID, ex.getMessage());
            }
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, ex.getMessage());
        }
    }

    @Override
    public TkTiktokBusinessCenterPublishRespVO pollPublishStatus(Long id) {
        TkTiktokBusinessPublishDO record = publishMapper.selectById(id);
        if (record == null) {
            throw exception(TK_TIKTOK_BUSINESS_PUBLISH_NOT_EXISTS);
        }
        dataScopeService.validateReadable(record.getTenantId(), record.getCompanyId(), null);
        accountService.getAccount(record.getBusinessAccountId());
        if (StrUtil.isBlank(record.getShareId())) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "该记录还没有官方 publish_id，无法轮询");
        }
        return pollAndStore(record);
    }

    @Override
    public TkTiktokBusinessCenterPublishRespVO pollPublishStatusByShareId(Long businessAccountId, String shareId) {
        if (StrUtil.isBlank(shareId)) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "publish_id 不能为空");
        }
        AccountContext ctx = open(businessAccountId);
        Map<String, Object> result = requireOfficialOk(apiClient.getPublishStatus(ctx.accessToken, ctx.openId, shareId));
        TkTiktokBusinessPublishDO existing = publishMapper.selectOne(TkTiktokBusinessPublishDO::getBusinessAccountId,
                businessAccountId, TkTiktokBusinessPublishDO::getShareId, shareId);
        if (existing != null) {
            applyStatus(existing, result);
            publishMapper.updateById(existing);
            return toPublishResp(existing, officialData(result));
        }
        TkTiktokBusinessCenterPublishRespVO vo = new TkTiktokBusinessCenterPublishRespVO();
        vo.setBusinessAccountId(businessAccountId);
        vo.setOpenId(ctx.openId);
        vo.setShareId(shareId);
        vo.setOfficialData(officialData(result));
        vo.setOfficialMessage(stringValue(result.get("message")));
        vo.setOfficialStatus(firstDataText(result, "status", "publish_status"));
        return vo;
    }

    @Override
    public PageResult<TkTiktokBusinessCenterPublishRespVO> getPublishPage(Long businessAccountId, PageParam pageParam) {
        if (businessAccountId != null) {
            accountService.getAccount(businessAccountId);
        }
        PageResult<TkTiktokBusinessPublishDO> page = publishMapper.selectPage(pageParam, businessAccountId,
                dataScopeService.getCurrentScope());
        return BeanUtils.toBean(page, TkTiktokBusinessCenterPublishRespVO.class);
    }

    @Override
    public Map<String, Object> getVideoSettings(Long businessAccountId) {
        AccountContext ctx = open(businessAccountId);
        return getVideoSettings(ctx);
    }

    Map<String, Object> getVideoSettings(AccountContext ctx) {
        return requireOfficialOk(apiClient.getVideoSettings(ctx.accessToken, ctx.openId));
    }

    @Override
    public Map<String, Object> suggestHashtags(Long businessAccountId, String keyword, String language) {
        AccountContext ctx = open(businessAccountId);
        return suggestHashtags(ctx, keyword, language);
    }

    Map<String, Object> suggestHashtags(AccountContext ctx, String keyword, String language) {
        if (StrUtil.isBlank(keyword)) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "请输入用于推荐话题的关键词");
        }
        return requireOfficialOk(apiClient.getHashtagSuggestion(ctx.accessToken, ctx.openId, keyword,
                StrUtil.blankToDefault(language, "zh-Hans")));
    }

    @Override
    public Map<String, Object> searchLocations(Long businessAccountId, String searchQuery) {
        AccountContext ctx = open(businessAccountId);
        return searchLocations(ctx, searchQuery);
    }

    Map<String, Object> searchLocations(AccountContext ctx, String searchQuery) {
        if (StrUtil.isBlank(searchQuery)) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "请输入地域搜索词");
        }
        return requireOfficialOk(apiClient.getPublishLocations(ctx.accessToken, ctx.openId, searchQuery));
    }

    @Override
    public Map<String, Object> listVideos(Long businessAccountId, Map<String, String> query) {
        AccountContext ctx = open(businessAccountId);
        return listVideos(ctx, query);
    }

    Map<String, Object> listVideos(AccountContext ctx, Map<String, String> query) {
        Map<String, String> params = copyOfficialQuery(query);
        params.put("business_id", ctx.openId);
        if (StrUtil.isBlank(params.get("fields"))) {
            params.put("fields", JsonUtils.toJsonString(VIDEO_LIST_FIELDS));
        }
        return requireOfficialOk(apiClient.listVideos(ctx.accessToken, params));
    }

    @Override
    public Map<String, Object> listComments(Long businessAccountId, Map<String, String> query) {
        AccountContext ctx = open(businessAccountId);
        return listComments(ctx, query);
    }

    Map<String, Object> listComments(AccountContext ctx, Map<String, String> query) {
        Map<String, String> params = requireVideoQuery(query, ctx.openId);
        return requireOfficialOk(apiClient.listComments(ctx.accessToken, params));
    }

    @Override
    public Map<String, Object> listCommentReplies(Long businessAccountId, Map<String, String> query) {
        AccountContext ctx = open(businessAccountId);
        return listCommentReplies(ctx, query);
    }

    Map<String, Object> listCommentReplies(AccountContext ctx, Map<String, String> query) {
        Map<String, String> params = requireVideoQuery(query, ctx.openId);
        if (StrUtil.isBlank(params.get("comment_id"))) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "查看回复需要 comment_id");
        }
        return requireOfficialOk(apiClient.listCommentReplies(ctx.accessToken, params));
    }

    @Override
    public Map<String, Object> createComment(Long businessAccountId, Map<String, Object> body) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return createComment(ctx, body);
    }

    Map<String, Object> createComment(AccountContext ctx, Map<String, Object> body) {
        Map<String, Object> payload = copyBody(body);
        payload.put("business_id", ctx.openId);
        if (payload.get("video_id") == null) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "发表评论需要 video_id");
        }
        if (payload.get("text") == null && payload.get("image_uri") == null) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "发表评论需要 text 或 image_uri");
        }
        return requireOfficialOk(apiClient.createComment(ctx.accessToken, payload));
    }

    @Override
    public Map<String, Object> createCommentReply(Long businessAccountId, Map<String, Object> body) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return createCommentReply(ctx, body);
    }

    Map<String, Object> createCommentReply(AccountContext ctx, Map<String, Object> body) {
        Map<String, Object> payload = copyBody(body);
        payload.put("business_id", ctx.openId);
        if (payload.get("video_id") == null || payload.get("comment_id") == null) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "回复评论需要 video_id 和 comment_id");
        }
        if (payload.get("text") == null && payload.get("image_uri") == null) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "回复评论需要 text 或 image_uri");
        }
        return requireOfficialOk(apiClient.createCommentReply(ctx.accessToken, payload));
    }

    @Override
    public Map<String, Object> likeComment(Long businessAccountId, String commentId, String action) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return likeComment(ctx, commentId, action);
    }

    Map<String, Object> likeComment(AccountContext ctx, String commentId, String action) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", ctx.openId);
        body.put("comment_id", commentId);
        body.put("action", StrUtil.blankToDefault(action, "LIKE"));
        return requireOfficialOk(apiClient.likeComment(ctx.accessToken, body));
    }

    @Override
    public Map<String, Object> hideComment(Long businessAccountId, String commentId, String videoId, String action) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return hideComment(ctx, commentId, videoId, action);
    }

    Map<String, Object> hideComment(AccountContext ctx, String commentId, String videoId, String action) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", ctx.openId);
        body.put("comment_id", commentId);
        body.put("video_id", videoId);
        body.put("action", StrUtil.blankToDefault(action, "HIDE"));
        return requireOfficialOk(apiClient.hideComment(ctx.accessToken, body));
    }

    @Override
    public Map<String, Object> deleteComment(Long businessAccountId, String commentId) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return deleteComment(ctx, commentId);
    }

    Map<String, Object> deleteComment(AccountContext ctx, String commentId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", ctx.openId);
        body.put("comment_id", commentId);
        return requireOfficialOk(apiClient.deleteComment(ctx.accessToken, body));
    }

    @Override
    public Map<String, Object> uploadCommentImage(Long businessAccountId, MultipartFile file) {
        AccountContext ctx = open(businessAccountId);
        return uploadCommentImage(ctx, file);
    }

    Map<String, Object> uploadCommentImage(AccountContext ctx, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "请选择评论图片");
        }
        try {
            return requireOfficialOk(apiClient.uploadCommentImage(ctx.accessToken, file.getBytes(),
                    file.getOriginalFilename(), file.getContentType()));
        } catch (Exception ex) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_API_FAILED, ex.getMessage());
        }
    }

    @Override
    public Map<String, Object> trendingSearch(Long businessAccountId, Boolean personalized) {
        AccountContext ctx = open(businessAccountId);
        return trendingSearch(ctx, personalized);
    }

    Map<String, Object> trendingSearch(AccountContext ctx, Boolean personalized) {
        return requireOfficialOk(apiClient.getTrendingSearch(ctx.accessToken, ctx.openId, personalized));
    }

    @Override
    public Map<String, Object> recommendedKeywords(Long businessAccountId, String query, Boolean personalized) {
        AccountContext ctx = open(businessAccountId);
        return recommendedKeywords(ctx, query, personalized);
    }

    Map<String, Object> recommendedKeywords(AccountContext ctx, String query, Boolean personalized) {
        if (StrUtil.isBlank(query)) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "请输入搜索词（官方参数名 query）");
        }
        return requireOfficialOk(apiClient.getRecommendedSearchKeywords(ctx.accessToken, ctx.openId, query, personalized));
    }

    @Override
    public Map<String, Object> updateSparkSetting(Long businessAccountId, String itemId, Boolean adPromotable,
                                                  Integer authorizationDays) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return updateSparkSetting(ctx, itemId, adPromotable, authorizationDays);
    }

    Map<String, Object> updateSparkSetting(AccountContext ctx, String itemId, Boolean adPromotable,
                                                  Integer authorizationDays) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", ctx.openId);
        body.put("item_id", itemId);
        body.put("is_ad_promotable", adPromotable != null ? adPromotable : Boolean.TRUE);
        if (authorizationDays != null) {
            body.put("authorization_days", authorizationDays);
        }
        return requireOfficialOk(apiClient.updatePostAuthorizeSetting(ctx.accessToken, body));
    }

    @Override
    public Map<String, Object> createSparkAuthorize(Long businessAccountId, String itemId, Integer authorizationDays) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return createSparkAuthorize(ctx, itemId, authorizationDays);
    }

    Map<String, Object> createSparkAuthorize(AccountContext ctx, String itemId, Integer authorizationDays) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", ctx.openId);
        body.put("item_id", itemId);
        if (authorizationDays != null) {
            body.put("authorization_days", authorizationDays);
        }
        return requireOfficialOk(apiClient.createPostAuthorize(ctx.accessToken, body));
    }

    @Override
    public Map<String, Object> getSparkStatus(Long businessAccountId, String itemId) {
        AccountContext ctx = open(businessAccountId);
        return getSparkStatus(ctx, itemId);
    }

    Map<String, Object> getSparkStatus(AccountContext ctx, String itemId) {
        return requireOfficialOk(apiClient.getPostAuthorizeStatus(ctx.accessToken, ctx.openId, itemId));
    }

    @Override
    public Map<String, Object> deleteSparkAuthorize(Long businessAccountId, String itemId) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return deleteSparkAuthorize(ctx, itemId);
    }

    Map<String, Object> deleteSparkAuthorize(AccountContext ctx, String itemId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", ctx.openId);
        body.put("item_id", itemId);
        return requireOfficialOk(apiClient.deletePostAuthorize(ctx.accessToken, body));
    }

    @Override
    public Map<String, Object> recommendSparkVideos(Long businessAccountId, Map<String, String> query) {
        AccountContext ctx = open(businessAccountId);
        return recommendSparkVideos(ctx, query);
    }

    Map<String, Object> recommendSparkVideos(AccountContext ctx, Map<String, String> query) {
        Map<String, String> params = copyOfficialQuery(query);
        params.put("business_id", ctx.openId);
        return requireOfficialOk(apiClient.recommendVideos(ctx.accessToken, params));
    }

    @Override
    public TkTiktokBusinessCenterTtoPrerequisiteVO getTtoPrerequisites() {
        TkTiktokBusinessCenterTtoPrerequisiteVO vo = new TkTiktokBusinessCenterTtoPrerequisiteVO();
        vo.setTcmConfigured(apiClient.isTcmAuthConfigured());
        boolean authorized = false;
        try {
            TkTiktokTtoTcmAccountPageReqVO pageReq = new TkTiktokTtoTcmAccountPageReqVO();
            pageReq.setPageNo(1);
            pageReq.setPageSize(20);
            PageResult<TkTiktokTtoTcmAccountRespVO> page = tcmAccountService.getPage(pageReq);
            authorized = page != null && page.getList() != null && page.getList().stream()
                    .anyMatch(item -> "AUTHORIZED".equals(item.getAuthStatus()));
        } catch (Exception ex) {
            log.info("[getTtoPrerequisites][tcm account query skipped, errorType({})]", ex.getClass().getSimpleName());
        }
        boolean hasConfiguredToken = StrUtil.isAllNotBlank(apiClient.getConfiguredTcmAccountId(),
                apiClient.getConfiguredTcmAccessToken());
        vo.setTcmAccountAuthorized(authorized || hasConfiguredToken);
        vo.setOfficialInviteReady(vo.isTcmConfigured() && vo.isTcmAccountAuthorized());
        if (!vo.isOfficialInviteReady()) {
            vo.setBlockedReason("品牌 TCM 未就绪，暂不能从官方活动列表拉取邀请链接。");
            vo.setHint("已有官方邀请链接时，可直接在本页使用已获授权的达人商务账号提交。");
        } else {
            vo.setHint("品牌 TCM 已就绪，可以从官方活动列表拉取邀请链接，再让达人加入并挂载视频。");
        }
        return vo;
    }

    @Override
    public Map<String, Object> joinCampaign(Long businessAccountId, String inviteLink) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        JsonNode response = requestCampaignJoin(ctx, inviteLink);
        Map<String, Object> result = requireOfficialOk(response);
        joinedCampaigns.recordSuccess(ctx.account, inviteLink.trim(), response);
        return result;
    }

    Map<String, Object> joinCampaign(AccountContext ctx, String inviteLink) {
        return requireOfficialOk(requestCampaignJoin(ctx, inviteLink));
    }

    Map<String, Object> relayJoinStatus(TkTiktokBusinessAccountDO account, String inviteLink) {
        TkTiktokOneSavedInvites.JoinDetail detail = joinedCampaigns.detail(account, TkTiktokOneSavedInvites.clean(inviteLink));
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("state", detail.getState().name());
        status.put("ongoingCollabs", detail.isOngoingCollabs());
        return status;
    }

    Map<String, Object> joinRelayCampaign(AccountContext ctx, String inviteLink) {
        String cleaned = TkTiktokOneSavedInvites.clean(inviteLink);
        JsonNode result = null;
        try {
            result = requestCampaignJoin(ctx, inviteLink);
            return requireOfficialOk(result);
        } finally {
            joinedCampaigns.recordRelayOutcome(ctx.account, cleaned, result);
        }
    }

    private JsonNode requestCampaignJoin(AccountContext ctx, String inviteLink) {
        if (StrUtil.isBlank(inviteLink)) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "加入活动需要官方 tto_invite_link");
        }
        return apiClient.joinCreatorCampaign(ctx.accessToken,
                TkTiktokOneAttachRules.joinBody(ctx.openId, inviteLink.trim()));
    }

    @Override
    public Map<String, Object> linkCampaignVideo(Long businessAccountId, String inviteLink, String videoId) {
        AccountContext ctx = open(businessAccountId);
        dataScopeService.validateWritable(ctx.account.getTenantId(), ctx.account.getCompanyId());
        return linkCampaignVideo(ctx, inviteLink, videoId);
    }

    Map<String, Object> linkCampaignVideo(AccountContext ctx, String inviteLink, String videoId) {
        if (StrUtil.hasBlank(inviteLink, videoId)) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "把视频挂到活动需要官方 tto_invite_link 和 video_id");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("creator_id", ctx.openId);
        body.put("tto_invite_link", inviteLink.trim());
        body.put("video_id", videoId.trim());
        return requireOfficialOk(apiClient.creatorLinkVideo(ctx.accessToken, body));
    }

    private AccountContext open(Long businessAccountId) {
        TkTiktokBusinessAccountDO account = accountService.getAuthorizedAccount(businessAccountId);
        String token;
        try {
            token = tokenService.getValidAccessToken(account.getId());
        } catch (RuntimeException ex) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_API_FAILED,
                    StrUtil.blankToDefault(ex.getMessage(), "无法获取有效的商务 Access Token"));
        }
        if (StrUtil.hasBlank(token, account.getOpenId())) {
            throw exception(cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_ACCOUNT_UNAUTHORIZED);
        }
        return new AccountContext(account, account.getOpenId(), token);
    }

    private String resolveVideoUrl(TkTiktokBusinessCenterPublishReqVO reqVO) {
        String raw = reqVO.getVideoUrl();
        Long tenantId = currentTenantId();
        Long companyId = currentCompanyId();
        if (StrUtil.isBlank(raw) && reqVO.getGenerationTaskId() != null) {
            TkGenerationTaskDO task = generationTaskMapper.selectById(reqVO.getGenerationTaskId());
            if (task == null || !TkGenerationStatusEnum.SUCCESS.equals(task.getStatus())
                    || StrUtil.isBlank(task.getOutputUrl())) {
                throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "所选系统成片不存在或还没有可发布的输出地址");
            }
            dataScopeService.validateReadable(task.getTenantId(), task.getCompanyId(), null);
            raw = task.getOutputUrl();
            tenantId = task.getTenantId();
            companyId = task.getCompanyId();
        }
        String verified = ensureVerifiedPublishUrl(raw, tenantId, companyId);
        ttoMultipartUpload.retainCompletedSource(verified, tenantId, companyId);
        return verified;
    }

    String resolveAttachmentVideo(Long generationId, String uploadedUrl, Long tenantId, Long companyId) {
        if (generationId != null) {
            TkGenerationTaskDO task = generationTaskMapper.selectById(generationId);
            if (task == null || !java.util.Objects.equals(tenantId, task.getTenantId())
                    || !java.util.Objects.equals(companyId, task.getCompanyId())
                    || !TkGenerationStatusEnum.SUCCESS.equals(task.getStatus()) || StrUtil.isBlank(task.getOutputUrl())) {
                throw TkBusinessSubmissionService.missing();
            }
            return ensureVerifiedPublishUrl(task.getOutputUrl(), tenantId, companyId);
        }
        try {
            ossObjectStorageService.requireOwnedObjectKey(uploadedUrl, tenantId, companyId);
        } catch (IllegalArgumentException ex) {
            throw TkBusinessSubmissionService.missing();
        }
        String verified = ensureVerifiedPublishUrl(uploadedUrl, tenantId, companyId);
        ttoMultipartUpload.retainCompletedSource(verified, tenantId, companyId);
        return verified;
    }

    private List<String> resolvePhotoUrls(TkTiktokBusinessCenterPublishReqVO reqVO) {
        List<String> images = reqVO.getPhotoImages();
        if (images == null || images.isEmpty()) {
            throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID, "图文发布需要至少 1 张已验证域名上的图片 URL");
        }
        if (images.size() > TkTiktokBusinessOrganicPublishRules.PHOTO_IMAGE_LIMIT) {
            throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID, "图文发布最多 35 张图片");
        }
        Long tenantId = currentTenantId();
        Long companyId = currentCompanyId();
        List<String> result = new ArrayList<>();
        for (String image : images) {
            result.add(ensureVerifiedPublishUrl(image, tenantId, companyId));
        }
        return result;
    }

    /**
     * Prefer an already-verified tpublish URL (including same-bucket OSS origin rewrite).
     * Otherwise copy or re-upload an owned object from the material bucket onto the publish bucket.
     * Never rewrite tkassetplant.fnn.net.cn to the verified host in place.
     */
    java.net.URI mapOpenOssVideo(String raw) {
        return TkBusinessOpenService.mapOssVideoUrl(raw, apiClient.getUrlPropertyDomain(), apiClient.getUrlPropertyOssOrigin());
    }

    private String ensureVerifiedPublishUrl(String raw, Long tenantId, Long companyId) {
        if (StrUtil.isBlank(raw)) {
            throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID, "缺少媒体地址");
        }
        try {
            return TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(
                    raw, apiClient.getUrlPropertyDomain(), apiClient.getUrlPropertyOssOrigin());
        } catch (IllegalArgumentException first) {
            if (!publishFilePreparationService.isEnabled() || tenantId == null || companyId == null) {
                throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID, first.getMessage());
            }
            try {
                String copied = publishFilePreparationService.prepareOwned(raw, tenantId, companyId);
                return TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(
                        copied, apiClient.getUrlPropertyDomain(), apiClient.getUrlPropertyOssOrigin());
            } catch (RuntimeException ex) {
                throw exception(TK_TIKTOK_BUSINESS_PUBLISH_URL_INVALID,
                        first.getMessage() + "；尝试拷贝到发布桶失败：" + ex.getMessage());
            }
        }
    }

    private boolean canPrepareToPublishBucket(String url) {
        if (!publishFilePreparationService.isEnabled() || StrUtil.isBlank(url)) {
            return false;
        }
        try {
            ossObjectStorageService.storageForUrl(url);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        String path = url;
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        String extension = FileUtil.extName(path).toLowerCase(Locale.ROOT);
        return java.util.Arrays.asList("mp4", "mov", "webm", "jpg", "jpeg", "webp", "png").contains(extension);
    }

    private Long currentTenantId() {
        TkUserScope scope = dataScopeService.getCurrentScope();
        return scope == null ? null : scope.getTenantId();
    }

    private Long currentCompanyId() {
        try {
            return dataScopeService.getWritableCompanyId(null);
        } catch (RuntimeException ex) {
            TkUserScope scope = dataScopeService.getCurrentScope();
            return scope == null ? null : scope.getCompanyId();
        }
    }

    private TkTiktokBusinessCenterPublishRespVO pollAndStore(TkTiktokBusinessPublishDO record) {
        String token = tokenService.getValidAccessToken(record.getBusinessAccountId());
        Map<String, Object> result = requireOfficialOk(
                apiClient.getPublishStatus(token, record.getOpenId(), record.getShareId()));
        applyStatus(record, result);
        publishMapper.updateById(record);
        return toPublishResp(record, officialData(result));
    }

    private void applyStatus(TkTiktokBusinessPublishDO record, Map<String, Object> result) {
        record.setOfficialMessage(stringValue(result.get("message")));
        record.setOfficialPayload(JsonUtils.toJsonString(result));
        record.setOfficialStatus(StrUtil.blankToDefault(firstDataText(result, "status", "publish_status"),
                record.getOfficialStatus()));
        record.setLastPollTime(LocalDateTime.now());
        String status = StrUtil.blankToDefault(record.getOfficialStatus(), "").toUpperCase(Locale.ROOT);
        if (status.contains("FAIL") || status.contains("ERROR")) {
            String reason = firstDataText(result, "reason", "fail_reason", "error_message", "error");
            record.setFailReason(StrUtil.blankToDefault(reason, record.getOfficialMessage()));
        }
    }

    private void tryRefreshAccountProfile(TkTiktokBusinessAccountDO account, Object data) {
        if (!(data instanceof Map)) {
            return;
        }
        Map<?, ?> map = (Map<?, ?>) data;
        boolean changed = false;
        String displayName = stringValue(map.get("display_name"));
        String username = stringValue(map.get("username"));
        String avatar = stringValue(firstNonNull(map.get("profile_image"), map.get("profileImage")));
        if (StrUtil.isNotBlank(displayName) && !displayName.equals(account.getDisplayName())) {
            account.setDisplayName(displayName);
            changed = true;
        }
        if (StrUtil.isNotBlank(username) && !username.equals(account.getUsername())) {
            account.setUsername(username);
            changed = true;
        }
        if (StrUtil.isNotBlank(avatar) && !avatar.equals(account.getAvatarUrl())) {
            account.setAvatarUrl(avatar);
            changed = true;
        }
        if (changed) {
            accountMapper.updateById(account);
        }
    }

    private Map<String, String> copyOfficialQuery(Map<String, String> query) {
        Map<String, String> params = new LinkedHashMap<>();
        if (query != null) {
            for (Map.Entry<String, String> entry : query.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                String key = entry.getKey();
                if ("businessAccountId".equals(key) || "business_account_id".equals(key)
                        || "personalized".equals(key)) {
                    continue;
                }
                params.put(key, entry.getValue());
            }
        }
        return params;
    }

    private Map<String, String> requireVideoQuery(Map<String, String> query, String openId) {
        Map<String, String> params = copyOfficialQuery(query);
        params.put("business_id", openId);
        if (StrUtil.isBlank(params.get("video_id"))) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_PARAM_INVALID, "需要 video_id（对应 /business/video/list/ 返回的 item_id）");
        }
        return params;
    }

    private Map<String, Object> requireOfficialOk(JsonNode root) {
        if (root == null || root.isMissingNode()) {
            throw exception(TK_TIKTOK_BUSINESS_CENTER_API_FAILED, "官方接口返回为空");
        }
        if (TkTiktokBusinessApiClient.isBusinessError(root)) {
            String message = TkTiktokBusinessApiClient.firstText(root, "message", "error", "msg");
            if (StrUtil.isBlank(message) && root.path("code").isValueNode()) {
                message = "code=" + root.path("code").asText();
            }
            throw exception(TK_TIKTOK_BUSINESS_CENTER_API_FAILED, StrUtil.blankToDefault(message, "未知错误"));
        }
        return JsonUtils.parseObject(root.toString(), Map.class);
    }

    private static Map<String, Object> copyBody(Map<String, Object> body) {
        return body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
    }

    @SuppressWarnings("unchecked")
    private static Object officialData(Map<String, Object> result) {
        if (result == null) {
            return null;
        }
        return result.get("data");
    }

    private static String firstDataText(Map<String, Object> result, String... keys) {
        Object data = officialData(result);
        if (data instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) data;
            for (String key : keys) {
                String value = stringValue(map.get(key));
                if (StrUtil.isNotBlank(value)) {
                    return value;
                }
            }
        }
        return null;
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Object firstNonNull(Object... values) {
        for (Object value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static TkTiktokBusinessCenterPublishRespVO toPublishResp(TkTiktokBusinessPublishDO record, Object officialData) {
        TkTiktokBusinessCenterPublishRespVO vo = BeanUtils.toBean(record, TkTiktokBusinessCenterPublishRespVO.class);
        vo.setOfficialData(officialData);
        return vo;
    }

    static final class AccountContext {
        private final TkTiktokBusinessAccountDO account;
        final String openId;
        final String accessToken;

        AccountContext(TkTiktokBusinessAccountDO account, String openId, String accessToken) {
            this.account = account;
            this.openId = openId;
            this.accessToken = accessToken;
        }
    }
}
