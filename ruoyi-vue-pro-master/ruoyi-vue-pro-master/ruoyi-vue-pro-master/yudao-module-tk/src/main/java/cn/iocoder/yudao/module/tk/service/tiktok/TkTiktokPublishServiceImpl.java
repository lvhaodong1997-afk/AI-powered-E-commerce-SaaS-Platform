package cn.iocoder.yudao.module.tk.service.tiktok;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.common.util.string.StrUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.*;
import cn.iocoder.yudao.module.tk.dal.dataobject.*;
import cn.iocoder.yudao.module.tk.dal.mysql.*;
import cn.iocoder.yudao.module.tk.service.generation.TkGenerationTaskService;
import cn.iocoder.yudao.module.tk.service.log.TkBusinessLogService;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.validation.annotation.Validated;

import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.*;

@Service
@Validated
@Slf4j
public class TkTiktokPublishServiceImpl implements TkTiktokPublishService {

    private static final String STATUS_PENDING = "PENDING";
    private static final String STATUS_PROCESSING = "PROCESSING";
    private static final String STATUS_SUCCESS = "SUCCESS";
    private static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_PARTIAL_SUCCESS = "PARTIAL_SUCCESS";
    private static final String STATUS_SCHEDULED = "SCHEDULED";
    private static final String STATUS_CANCELLED = "CANCELLED";
    private static final String TIKTOK_STATUS_UPLOAD_PENDING = "UPLOAD_PENDING";
    private static final String POST_MODE_MANUAL_REGISTER = "MANUAL_REGISTER";
    private static final String MANUAL_REGISTER_ACCOUNT_NAME = "手动登记";
    private static final String LINK_WAITING_PUBLIC_REVIEW = "WAITING_PUBLIC_REVIEW";
    private static final String LINK_AVAILABLE = "AVAILABLE";
    private static final String LINK_PERMISSION_REQUIRED = "PERMISSION_REQUIRED";
    private static final String LINK_FAILED = "FAILED";
    private static final int MAX_LINK_CAPTURE_RETRIES = 30;
    private static final String SOURCE_GENERATED = "GENERATED";
    private static final String SOURCE_UPLOADED = "UPLOADED";
    private static final long STATUS_SYNC_INTERVAL_MINUTES = 2L;
    private static final long PENDING_RECOVERY_DELAY_MINUTES = 1L;

    private final ExecutorService retryExecutorService = Executors.newFixedThreadPool(2);
    // Bound interactive permission queries independently of background publishing retries.
    private final ExecutorService creatorPreviewExecutor = new ThreadPoolExecutor(2, 2, 0L,
            TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2));
    private final long creatorPreviewTimeoutMillis = Math.max(1L, Math.min(45_000L,
            Long.getLong("tk.tiktok.creator-preview-timeout-millis", 45_000L)));
    private final Set<Long> queuedPublishTaskIds = ConcurrentHashMap.newKeySet();

    @Resource
    private TkTiktokPullSourceResolver pullSourceResolver;
    @Resource private cn.iocoder.yudao.module.tk.service.upload.TkPublishFilePreparationService filePreparationService;
    private boolean dualBucketEnabled() { return filePreparationService != null && filePreparationService.isEnabled(); }
    @Resource
    private TkTiktokPublishRequestBudget requestBudget;
    @Resource
    private cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiSecretCipher secretCipher;
    @Resource
    private TkTiktokAccountMapper accountMapper;
    @Resource
    private TkTiktokPublishTaskMapper publishTaskMapper;
    @Resource
    private TkTiktokPublishDetailMapper publishDetailMapper;
    @Resource
    private TkTiktokPublishPostMapper publishPostMapper;
    @Resource
    private TkGenerationTaskMapper generationTaskMapper;
    @Resource
    private TkTiktokPublishMediaMapper publishMediaMapper;
    @Resource
    private TkGenerationTaskService generationTaskService;
    @Resource
    private TkTiktokAccountService accountService;
    @Resource
    private TkTiktokAccountGroupService groupService;
    @Resource
    private TkTiktokApiClient apiClient;
    @Resource
    private TkTiktokTokenService tokenService;
    @Resource
    private TkDataScopeService dataScopeService;
    @Resource
    private TkBusinessLogService businessLogService;
    @Resource
    private TkTiktokPublishMediaUploadService mediaUploadService;
    @Resource
    private TkTiktokScheduledMediaService scheduledMediaService;
    @Resource
    private PlatformTransactionManager transactionManager;

    @Override
    public TkTiktokOverviewRespVO getOverview() {
        TkUserScope scope = dataScopeService.getCurrentScope();
        TkTiktokOverviewRespVO respVO = new TkTiktokOverviewRespVO();
        respVO.setAuthorizedAccountCount(accountMapper.selectAuthorizedCount(scope));
        respVO.setPendingPublishCount(publishTaskMapper.selectPendingCount(scope));
        respVO.setFailedPublishCount(publishTaskMapper.selectFailedCount(scope));
        respVO.setTokenAbnormalCount(accountMapper.selectTokenAbnormalCount(scope));
        return respVO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createPublishTask(TkTiktokPublishCreateReqVO reqVO) {
        validateVideoSource(reqVO);
        TkGenerationTaskDO generationTask = null;
        TkTiktokPublishMediaDO uploadedVideo = null;
        if (isPhoto(reqVO.getMediaType())) {
            uploadedVideo = validatePhotoMedia(reqVO);
        } else if (reqVO.getGenerationTaskId() != null) {
            generationTask = generationTaskService.getGenerationTask(reqVO.getGenerationTaskId());
            if (!"SUCCESS".equals(generationTask.getStatus()) || StrUtil.isBlank(generationTask.getOutputUrl())) {
                throw exception(TK_TIKTOK_PUBLISH_VIDEO_REQUIRED);
            }
        } else {
            uploadedVideo = publishMediaMapper.selectById(reqVO.getUploadedVideoId());
            if (!isUsableUploadedVideo(uploadedVideo)) {
                throw exception(TK_TIKTOK_PUBLISH_VIDEO_REQUIRED);
            }
            dataScopeService.validateWritable(uploadedVideo.getTenantId(), uploadedVideo.getCompanyId());
        }
        List<TkTiktokAccountDO> accounts = resolveAccounts(reqVO);
        if (CollUtil.isEmpty(accounts)) {
            throw exception(TK_TIKTOK_PUBLISH_ACCOUNT_REQUIRED);
        }
        Long tenantId = generationTask != null ? generationTask.getTenantId() : uploadedVideo.getTenantId();
        Long[] result = new Long[1];
        TkGenerationTaskDO finalGenerationTask = generationTask;
        TkTiktokPublishMediaDO finalUploadedVideo = uploadedVideo;
        TenantUtils.execute(tenantId, () -> {
            result[0] = createPublishTaskWithinTenant(reqVO, finalGenerationTask, finalUploadedVideo, accounts);
        });
        return result[0];
    }

    @Override
    public Map<Long, TkTiktokApiClient.CreatorInfo> queryPublishCreators(TkTiktokPublishCreateReqVO reqVO) {
        List<TkTiktokAccountDO> accounts = resolveAccounts(reqVO);
        if (CollUtil.isEmpty(accounts)) throw exception(TK_TIKTOK_PUBLISH_ACCOUNT_REQUIRED);
        for (TkTiktokAccountDO account : accounts) {
            if (!"AUTHORIZED".equals(account.getAuthStatus())) throw exception(TK_TIKTOK_ACCOUNT_NOT_AUTHORIZED);
        }
        Future<Map<Long, TkTiktokApiClient.CreatorInfo>> future;
        try {
            future = creatorPreviewExecutor.submit(() -> loadPublishCreators(accounts));
        } catch (RejectedExecutionException ex) {
            throw invalidParamException("读取账号发布权限繁忙，请稍后点击重试；已上传的图片无需重新上传");
        }
        try {
            return future.get(creatorPreviewTimeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            throw invalidParamException("读取 TikTok 账号发布权限超时，请点击重试；已上传的图片无需重新上传");
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw invalidParamException("读取账号发布权限已中断，请稍后重试");
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException) throw (RuntimeException) ex.getCause();
            throw new IllegalStateException("读取账号发布权限失败，请稍后重试", ex.getCause());
        }
    }

    private Map<Long, TkTiktokApiClient.CreatorInfo> loadPublishCreators(List<TkTiktokAccountDO> accounts) {
        Map<Long, TkTiktokApiClient.CreatorInfo> result = new LinkedHashMap<>();
        for (TkTiktokAccountDO account : accounts) {
            TenantUtils.execute(account.getTenantId(), () -> {
                TkTiktokApiClient.CreatorInfo creator = queryCreatorInfoWithRetry(account.getId());
                if (!creator.isSuccess()) throw invalidParamException("读取 TikTok 账号发布权限失败：{}", creator.getFailReason());
                result.put(account.getId(), creator);
            });
        }
        return result;
    }

    static void validateVideoSource(TkTiktokPublishCreateReqVO reqVO) {
        if (reqVO == null) throw new IllegalArgumentException("发布请求不能为空");
        if (StrUtil.isNotBlank(reqVO.getMediaType()) && !"VIDEO".equals(reqVO.getMediaType()) && !isPhoto(reqVO.getMediaType())) {
            throw new IllegalArgumentException("不支持的媒体类型");
        }
        if (isPhoto(reqVO.getMediaType())) {
            if (reqVO.getGenerationTaskId() != null || reqVO.getUploadedVideoId() != null
                    || StrUtil.isNotBlank(reqVO.getPhotoUrls()) || CollUtil.isEmpty(reqVO.getUploadedPhotoIds())
                    || reqVO.getUploadedPhotoIds().size() > 35 || reqVO.getUploadedPhotoIds().contains(null)) {
                throw new IllegalArgumentException("图文请只提交 1-35 个已上传的图片 ID");
            }
            String mode = reqVO.getPostMode();
            if (StrUtil.isNotBlank(mode) && !StrUtil.equalsAny(mode, "DIRECT_POST", "UPLOAD_TO_INBOX")) {
                throw new IllegalArgumentException("图文发布模式无效");
            }
            return;
        }
        boolean generated = reqVO != null && reqVO.getGenerationTaskId() != null;
        boolean uploaded = reqVO != null && reqVO.getUploadedVideoId() != null;
        if (generated == uploaded) {
            throw new IllegalArgumentException("生成任务和上传视频必须二选一");
        }
    }

    static boolean isUsableUploadedVideo(TkTiktokPublishMediaDO media) {
        return media != null
                && StrUtil.isNotBlank(media.getFileUrl())
                && (media.getMimeType() == null || !media.getMimeType().startsWith("image/"))
                && "READY".equalsIgnoreCase(media.getStatus());
    }

    private static boolean isPhoto(String mediaType) {
        return "PHOTO".equalsIgnoreCase(mediaType);
    }

    private TkTiktokPublishMediaDO validatePhotoMedia(TkTiktokPublishCreateReqVO reqVO) {
        TkTiktokPublishMediaDO first = null;
        List<String> urls = new ArrayList<>();
        for (Long id : reqVO.getUploadedPhotoIds()) {
            TkTiktokPublishMediaDO media = publishMediaMapper.selectById(id);
            if (media == null || !"READY".equals(media.getStatus()) || StrUtil.isBlank(media.getFileUrl())
                    || !Arrays.asList("image/jpeg", "image/webp").contains(media.getMimeType())
                    || media.getFileSize() == null || media.getFileSize() <= 0 || media.getFileSize() > 20L * 1024 * 1024) {
                throw new IllegalArgumentException("图片不存在、未就绪或格式不受支持");
            }
            dataScopeService.validateWritable(media.getTenantId(), media.getCompanyId());
            if (first != null && (!Objects.equals(first.getTenantId(), media.getTenantId())
                    || !Objects.equals(first.getCompanyId(), media.getCompanyId()))) {
                throw new IllegalArgumentException("同一图文的图片必须属于同一租户和公司");
            }
            if (first == null) first = media;
            urls.add(media.getFileUrl());
        }
        int coverIndex = reqVO.getPhotoCoverIndex() == null ? 0 : reqVO.getPhotoCoverIndex();
        TkTiktokApiClient.buildPhotoPostPayload(reqVO.getTitle(), reqVO.getCaption(), urls, coverIndex);
        reqVO.setPhotoCoverIndex(coverIndex);
        reqVO.setPhotoUrls(JsonUtils.toJsonString(urls));
        return first;
    }

    static LocalDateTime validateScheduledRequest(TkTiktokPublishCreateReqVO reqVO, int accountCount,
                                                  LocalDateTime now) {
        LocalDateTime scheduledAt = parseScheduledAt(reqVO == null ? null : reqVO.getScheduledAt());
        if (scheduledAt == null) {
            return null;
        }
        if (!scheduledAt.isAfter(now)) {
            throw new IllegalArgumentException("计划发布时间必须晚于当前时间");
        }
        if (accountCount != 1) {
            throw new IllegalArgumentException("定时发布首版只支持单个 TikTok 账号");
        }
        if (!"DIRECT_POST".equals(reqVO.getPostMode())) {
            throw new IllegalArgumentException("定时发布首版只支持 DIRECT_POST");
        }
        return scheduledAt;
    }

    static LocalDateTime parseScheduledAt(String raw) {
        if (StrUtil.isBlank(raw)) {
            return null;
        }
        String value = raw.trim();
        try {
            return OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            try {
                return ZonedDateTime.parse(value).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
            } catch (DateTimeParseException ignoredAgain) {
                try {
                    return LocalDateTime.parse(value);
                } catch (DateTimeParseException invalid) {
                    throw new IllegalArgumentException("scheduledAt 必须是 ISO-8601 日期时间", invalid);
                }
            }
        }
    }

    @Override
    public PageResult<TkTiktokPublishTaskRespVO> getTaskPage(TkTiktokPublishTaskPageReqVO reqVO) {
        PageResult<TkTiktokPublishTaskDO> pageResult = publishTaskMapper.selectPage(reqVO, dataScopeService.getCurrentScope());
        return new PageResult<>(BeanUtils.toBean(pageResult.getList(), TkTiktokPublishTaskRespVO.class), pageResult.getTotal());
    }

    @Override
    public PageResult<TkTiktokPublishDetailRespVO> getDetailPage(TkTiktokPublishDetailPageReqVO reqVO) {
        PageResult<TkTiktokPublishDetailDO> pageResult = publishDetailMapper.selectPage(reqVO, dataScopeService.getCurrentScope());
        Set<Long> syncedTaskIds = syncStaleProcessingDetails(pageResult.getList());
        if (CollUtil.isNotEmpty(syncedTaskIds)) {
            pageResult = publishDetailMapper.selectPage(reqVO, dataScopeService.getCurrentScope());
        }
        return new PageResult<>(BeanUtils.toBean(pageResult.getList(), TkTiktokPublishDetailRespVO.class), pageResult.getTotal());
    }

    @Override
    public PageResult<TkTiktokPublishPostRespVO> getPostPage(TkTiktokPublishPostPageReqVO reqVO) {
        PageResult<TkTiktokPublishPostDO> pageResult = publishPostMapper.selectPage(reqVO, dataScopeService.getCurrentScope());
        return new PageResult<>(BeanUtils.toBean(pageResult.getList(), TkTiktokPublishPostRespVO.class), pageResult.getTotal());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TkTiktokPublishDetailRespVO syncPublishLinks(Long detailId) {
        TkTiktokPublishDetailDO detail = validateDetailReadable(detailId);
        if (StrUtil.isBlank(detail.getPublishId())) {
            throw new IllegalArgumentException("TikTok 尚未返回 publish_id，暂时无法获取公开视频链接");
        }
        syncProcessingDetail(detail);
        return BeanUtils.toBean(detail, TkTiktokPublishDetailRespVO.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TkTiktokPublishUrlRespVO registerPublishUrl(TkTiktokPublishUrlRegisterReqVO reqVO) {
        TkGenerationTaskDO generationTask = generationTaskService.getGenerationTask(reqVO.getGenerationTaskId());
        if (!STATUS_SUCCESS.equals(generationTask.getStatus()) || StrUtil.isBlank(generationTask.getOutputUrl())) {
            throw exception(TK_TIKTOK_PUBLISH_VIDEO_REQUIRED);
        }
        dataScopeService.validateWritable(generationTask.getTenantId(), generationTask.getCompanyId());
        String publishUrl = normalizePublishUrl(reqVO.getPublishUrl());
        TkTiktokPublishDetailDO detail = resolvePublishUrlTarget(reqVO, generationTask);
        LocalDateTime now = LocalDateTime.now();
        detail.setPublishUrl(publishUrl);
        detail.setPublishUrlRegisteredTime(now);
        detail.setLastSyncTime(now);
        publishDetailMapper.updateById(new TkTiktokPublishDetailDO()
                .setId(detail.getId())
                .setPublishUrl(publishUrl)
                .setPublishUrlRegisteredTime(now)
                .setLastSyncTime(now));
        return toPublishUrlResp(detail);
    }

    @Override
    public Map<Long, TkTiktokPublishUrlRespVO> getLatestPublishUrlMap(Collection<Long> generationTaskIds) {
        List<TkTiktokPublishDetailDO> details = publishDetailMapper.selectRegisteredByGenerationTaskIds(generationTaskIds);
        Map<Long, TkTiktokPublishUrlRespVO> result = new LinkedHashMap<>();
        for (TkTiktokPublishDetailDO detail : details) {
            if (detail.getGenerationTaskId() != null && !result.containsKey(detail.getGenerationTaskId())) {
                result.put(detail.getGenerationTaskId(), toPublishUrlResp(detail));
            }
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void retry(Long detailId) {
        TkTiktokPublishDetailDO detail = validateDetailReadable(detailId);
        if (!STATUS_FAILED.equals(detail.getStatus())) {
            throw exception(TK_TIKTOK_PUBLISH_RETRY_STATUS_INVALID);
        }
        TkTiktokPublishTaskDO task = publishTaskMapper.selectById(detail.getPublishTaskId());
        if (task != null && "CLEANED".equals(task.getScheduledMediaStatus())) {
            throw new IllegalStateException("定时发布素材已清理，请重新创建发布任务");
        }
        if ("INIT_IN_FLIGHT".equals(detail.getInitPhase()) || "RECOVERY_REQUIRED".equals(detail.getInitPhase())
                || (StrUtil.isNotBlank(detail.getPublishId()) && !("FAILED".equals(detail.getTiktokStatus()) && "REMOTE_FAILED".equals(detail.getInitPhase())))) {
            throw new IllegalStateException("远端发布尚未确认失败，禁止重复提交");
        }
        int nextRetry = detail.getRetryCount() == null ? 1 : detail.getRetryCount() + 1;
        LocalDateTime now = LocalDateTime.now();
        int reset = publishDetailMapper.update(null, executionFence(detail, detail.getPublishId())
                .eq(TkTiktokPublishDetailDO::getStatus, STATUS_FAILED)
                .and(w -> w.isNull(TkTiktokPublishDetailDO::getInitPhase)
                        .or().notIn(TkTiktokPublishDetailDO::getInitPhase, "INIT_IN_FLIGHT", "RECOVERY_REQUIRED"))
                .set(TkTiktokPublishDetailDO::getStatus, STATUS_PENDING)
                .set(TkTiktokPublishDetailDO::getTiktokStatus, "RETRY_PENDING")
                .set(TkTiktokPublishDetailDO::getRetryCount, nextRetry)
                .set(TkTiktokPublishDetailDO::getInitPhase, null)
                .set(TkTiktokPublishDetailDO::getInitStartedAt, null)
                .set(TkTiktokPublishDetailDO::getTransferSource, null)
                .set(TkTiktokPublishDetailDO::getPullUrlCipher, null)
                .set(TkTiktokPublishDetailDO::getSourceFileSize, null)
                .set(TkTiktokPublishDetailDO::getNextPollTime, null)
                .set(TkTiktokPublishDetailDO::getDownloadedBytes, null)
                .set(TkTiktokPublishDetailDO::getPublishId, null)
                .set(TkTiktokPublishDetailDO::getPublishUrl, null)
                .set(TkTiktokPublishDetailDO::getPublishUrlRegisteredTime, null)
                .set(TkTiktokPublishDetailDO::getLinkCaptureStatus, null)
                .set(TkTiktokPublishDetailDO::getLinkRetryCount, 0)
                .set(TkTiktokPublishDetailDO::getLinkNextRetryTime, null)
                .set(TkTiktokPublishDetailDO::getLinkLastError, null)
                .set(TkTiktokPublishDetailDO::getPublicPostCount, 0)
                .set(TkTiktokPublishDetailDO::getFailReason, null)
                .set(TkTiktokPublishDetailDO::getLastSyncTime, now));
        if (reset != 1) {
            throw new IllegalStateException("发布明细已被其他请求更新，请刷新后重试");
        }
        detail.setInitPhase(null);
        detail.setInitStartedAt(null);
        detail.setTransferSource(null);
        detail.setPullUrlCipher(null);
        detail.setSourceFileSize(null);
        detail.setNextPollTime(null);
        detail.setDownloadedBytes(null);
        detail.setStatus(STATUS_PENDING);
        detail.setTiktokStatus("RETRY_PENDING");
        detail.setPublishId(null);
        detail.setPublishUrl(null);
        detail.setPublishUrlRegisteredTime(null);
        detail.setLinkCaptureStatus(null);
        detail.setLinkRetryCount(0);
        detail.setLinkNextRetryTime(null);
        detail.setLinkLastError(null);
        detail.setPublicPostCount(0);
        detail.setFailReason(null);
        detail.setRetryCount(nextRetry);
        detail.setLastSyncTime(now);
        refreshTaskSummary(detail.getPublishTaskId());
        submitRetryAfterCommit(detail.getTenantId(), detail.getId(), detail.getPublishTaskId());
    }

    @Override
    public void syncStatus(Long taskId) {
        TkTiktokPublishTaskDO task = validateTaskReadable(taskId);
        if (STATUS_SCHEDULED.equals(task.getStatus())
                && STATUS_SCHEDULED.equals(task.getScheduleStatus())) {
            throw new IllegalStateException("定时发布任务尚未到执行时间");
        }
        List<TkTiktokPublishDetailDO> details = publishDetailMapper.selectListByTaskId(task.getId());
        for (TkTiktokPublishDetailDO detail : details) {
            if (STATUS_PENDING.equals(detail.getStatus())) {
                processDetail(detail);
            } else if (STATUS_PROCESSING.equals(detail.getStatus())) {
                syncProcessingDetail(detail);
            }
        }
        refreshTaskSummary(task.getId());
    }

    private TkTiktokPublishDetailDO resolvePublishUrlTarget(TkTiktokPublishUrlRegisterReqVO reqVO,
                                                            TkGenerationTaskDO generationTask) {
        if (reqVO.getPublishDetailId() != null) {
            TkTiktokPublishDetailDO detail = validateDetailReadable(reqVO.getPublishDetailId());
            if (!generationTask.getId().equals(detail.getGenerationTaskId())) {
                throw new IllegalArgumentException("发布明细不属于当前生成任务");
            }
            return detail;
        }
        TkTiktokPublishDetailDO latest = publishDetailMapper.selectLatestRegisteredTargetByGenerationTaskId(generationTask.getId());
        if (latest != null) {
            dataScopeService.validateReadable(latest.getTenantId(), latest.getCompanyId(), latest.getCreator());
            return latest;
        }
        return createManualPublishDetail(generationTask);
    }

    private TkTiktokPublishDetailDO createManualPublishDetail(TkGenerationTaskDO generationTask) {
        TkTiktokPublishTaskDO task = TkTiktokPublishTaskDO.builder()
                .businessTraceId(generationTask.getBusinessTraceId())
                .companyId(generationTask.getCompanyId())
                .generationTaskId(generationTask.getId())
                .title(StrUtil.blankToDefault(generationTask.getTitle(), "TikTok 视频手动登记"))
                .caption(generationTask.getScriptText())
                .videoUrl(generationTask.getOutputUrl())
                .postMode(POST_MODE_MANUAL_REGISTER)
                .privacyLevel(null)
                .accountCount(1)
                .successCount(1)
                .failedCount(0)
                .pendingCount(0)
                .status(STATUS_SUCCESS)
                .build();
        task.setTenantId(generationTask.getTenantId());
        publishTaskMapper.insert(task);
        TkTiktokPublishDetailDO detail = TkTiktokPublishDetailDO.builder()
                .businessTraceId(generationTask.getBusinessTraceId())
                .companyId(generationTask.getCompanyId())
                .publishTaskId(task.getId())
                .generationTaskId(generationTask.getId())
                .accountId(null)
                .accountDisplayName(MANUAL_REGISTER_ACCOUNT_NAME)
                .status(STATUS_SUCCESS)
                .tiktokStatus("MANUAL_REGISTERED")
                .postMode(POST_MODE_MANUAL_REGISTER)
                .retryCount(0)
                .build();
        detail.setTenantId(generationTask.getTenantId());
        publishDetailMapper.insert(detail);
        return detail;
    }

    private String normalizePublishUrl(String publishUrl) {
        String normalized = StrUtil.trim(publishUrl);
        if (!StrUtil.startWithIgnoreCase(normalized, "http://")
                && !StrUtil.startWithIgnoreCase(normalized, "https://")) {
            throw new IllegalArgumentException("发布链接必须是 http 或 https 地址");
        }
        return normalized;
    }

    private TkTiktokPublishUrlRespVO toPublishUrlResp(TkTiktokPublishDetailDO detail) {
        TkTiktokPublishUrlRespVO respVO = new TkTiktokPublishUrlRespVO();
        respVO.setGenerationTaskId(detail.getGenerationTaskId());
        respVO.setPublishTaskId(detail.getPublishTaskId());
        respVO.setPublishDetailId(detail.getId());
        respVO.setAccountId(detail.getAccountId());
        respVO.setAccountDisplayName(detail.getAccountDisplayName());
        respVO.setPublishUrl(detail.getPublishUrl());
        respVO.setPublishUrlRegisteredTime(detail.getPublishUrlRegisteredTime());
        return respVO;
    }

    @Override
    public int syncStaleProcessingStatus(int limit) {
        LocalDateTime now = LocalDateTime.now();
        publishDetailMapper.classifyStaleUnknownInit(now.minusMinutes(15), Math.max(1, Math.min(limit, 200)));
        List<TkTiktokPublishDetailDO> details = publishDetailMapper.selectDueProcessingList(now, limit);
        List<TkTiktokPublishDetailDO> reserved = new ArrayList<>();
        for (TkTiktokPublishDetailDO detail : details) {
            LocalDateTime next = TkTiktokStatusPollSchedule.nextPollTime(now, detail.getLastSyncTime(), detail.getNextPollTime(), detail.getId());
            if (publishDetailMapper.reserveStatusPoll(detail.getId(), now, next) == 1) {
                detail.setNextPollTime(next);
                reserved.add(detail);
            }
        }
        return syncProcessingDetails(reserved).size();
    }

    @Override
    public int resumePendingPublishTasks(int limit) {
        List<TkTiktokPublishDetailDO> details = publishDetailMapper.selectStalePendingList(
                LocalDateTime.now().minusMinutes(PENDING_RECOVERY_DELAY_MINUTES), limit);
        Map<Long, Long> taskTenants = new LinkedHashMap<>();
        for (TkTiktokPublishDetailDO detail : details) {
            if (detail.getPublishTaskId() != null && detail.getTenantId() != null) {
                taskTenants.putIfAbsent(detail.getPublishTaskId(), detail.getTenantId());
            }
        }
        int submitted = 0;
        for (Map.Entry<Long, Long> entry : taskTenants.entrySet()) {
            if (submitPublishTask(entry.getValue(), entry.getKey())) {
                submitted++;
            }
        }
        return submitted;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reschedule(TkTiktokPublishScheduleReqVO reqVO) {
        LocalDateTime scheduledAt = parseScheduledAt(reqVO.getScheduledAt());
        if (scheduledAt == null || !scheduledAt.isAfter(LocalDateTime.now())) {
            throw new IllegalArgumentException("计划发布时间必须晚于当前时间");
        }
        TkTiktokPublishTaskDO task = publishTaskMapper.selectById(reqVO.getTaskId());
        if (task == null) {
            throw exception(TK_TIKTOK_PUBLISH_TASK_NOT_EXISTS);
        }
        dataScopeService.validateWritable(task.getTenantId(), task.getCompanyId());
        if (!STATUS_SCHEDULED.equals(task.getStatus()) || !STATUS_SCHEDULED.equals(task.getScheduleStatus())) {
            throw new IllegalStateException("定时任务已开始执行，不能改期");
        }
        int version = task.getScheduleVersion() == null ? 0 : task.getScheduleVersion();
        if (publishTaskMapper.rescheduleScheduled(task.getId(), version, scheduledAt) != 1) {
            throw new IllegalStateException("定时任务已开始执行，不能改期");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelScheduled(Long taskId) {
        TkTiktokPublishTaskDO task = publishTaskMapper.selectById(taskId);
        if (task == null) {
            throw exception(TK_TIKTOK_PUBLISH_TASK_NOT_EXISTS);
        }
        dataScopeService.validateWritable(task.getTenantId(), task.getCompanyId());
        if (!STATUS_SCHEDULED.equals(task.getStatus()) || !STATUS_SCHEDULED.equals(task.getScheduleStatus())) {
            throw new IllegalStateException("定时任务已开始执行，不能取消");
        }
        int version = task.getScheduleVersion() == null ? 0 : task.getScheduleVersion();
        LocalDateTime now = LocalDateTime.now();
        if (publishTaskMapper.cancelScheduled(task.getId(), version, now) != 1) {
            throw new IllegalStateException("定时任务已开始执行，不能取消");
        }
        if (publishDetailMapper.cancelScheduled(task.getId(), now) < 1) {
            throw new IllegalStateException("定时任务明细已开始执行，不能取消");
        }
        task.setStatus(STATUS_CANCELLED);
        cleanupScheduledMediaAfterCommit(task);
    }

    @Override
    public int dispatchDueScheduled(int limit) {
        LocalDateTime now = LocalDateTime.now();
        List<TkTiktokPublishTaskDO> due = publishTaskMapper.selectDueScheduled(now,
                Math.max(1, Math.min(limit, 200)));
        List<TkTiktokPublishTaskDO> claimed = new ArrayList<>();
        for (TkTiktokPublishTaskDO task : due) {
            boolean accepted;
            try {
                accepted = claimScheduledTask(task, now);
            } catch (RuntimeException ex) {
                log.warn("[dispatchDueScheduled][taskId({}) claim failed; later tasks continue]", task.getId(), ex);
                continue;
            }
            if (accepted) {
                claimed.add(task);
            }
        }
        claimed.forEach(task -> submitPublishTask(task.getTenantId(), task.getId()));
        return claimed.size();
    }

    private boolean claimScheduledTask(TkTiktokPublishTaskDO task, LocalDateTime now) {
        if (transactionManager == null) {
            return claimScheduledTaskInTransaction(task, now);
        }
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Boolean claimed = transaction.execute(status -> claimScheduledTaskInTransaction(task, now));
        return Boolean.TRUE.equals(claimed);
    }

    private boolean claimScheduledTaskInTransaction(TkTiktokPublishTaskDO task, LocalDateTime now) {
        int version = task.getScheduleVersion() == null ? 0 : task.getScheduleVersion();
        if (publishTaskMapper.claimScheduled(task.getId(), version, now) != 1) {
            return false;
        }
        if (publishDetailMapper.activateScheduled(task.getId()) > 0) {
            return true;
        }
        String reason = "定时发布任务缺少可激活明细";
        int terminalized = publishTaskMapper.failClaimedScheduled(task.getId(), version + 1, reason, now);
        if (terminalized != 1) {
            throw new IllegalStateException(reason + "，且失败终态写入失败");
        }
        cleanupScheduledMediaAfterCommit(task);
        log.warn("[claimScheduledTaskInTransaction][taskId({}) {}]", task.getId(), reason);
        return false;
    }

    private Long createPublishTaskWithinTenant(TkTiktokPublishCreateReqVO reqVO, TkGenerationTaskDO generationTask,
                                               TkTiktokPublishMediaDO uploadedVideo, List<TkTiktokAccountDO> accounts) {
        String postMode = StrUtil.blankToDefault(reqVO.getPostMode(), apiClient.getDefaultPostMode());
        boolean photo = isPhoto(reqVO.getMediaType());
        boolean uploaded = uploadedVideo != null;
        Long tenantId = uploaded ? uploadedVideo.getTenantId() : generationTask.getTenantId();
        Long companyId = uploaded ? uploadedVideo.getCompanyId() : generationTask.getCompanyId();
        String businessTraceId = uploaded
                ? "UPLOAD-" + UUID.randomUUID().toString().replace("-", "")
                : generationTask.getBusinessTraceId();
        String videoUrl = photo ? null : uploaded ? uploadedVideo.getFileUrl() : generationTask.getOutputUrl();
        String defaultTitle = photo ? "TikTok 图文发布" : uploaded ? uploadedVideo.getFileName() : generationTask.getTitle();
        LocalDateTime scheduledAt = validateScheduledRequest(reqVO, accounts.size(), LocalDateTime.now());
        boolean scheduled = scheduledAt != null;
        if (photo) {
            for (TkTiktokAccountDO account : accounts) {
                if (!Objects.equals(tenantId, account.getTenantId()) || !Objects.equals(companyId, account.getCompanyId())) {
                    throw new IllegalArgumentException("图文账号和图片必须属于同一租户和公司");
                }
                for (String url : JsonUtils.parseArray(reqVO.getPhotoUrls(), String.class)) {
                    if (!dualBucketEnabled() && !pullSourceResolver.isCandidate(url, account.getId(), clientFor(account).getVerifiedPullDomain())) {
                        throw invalidParamException("图文需要启用图片域名直拉，并将所选账号加入拉取白名单；请检查 TikTok 已验证域名配置");
                    }
                }
            }
        }
        boolean preferPull = dualBucketEnabled() || photo || pullSourceResolver != null && (scheduled
                ? accounts.stream().allMatch(account -> pullSourceResolver.resolve(videoUrl, account.getId(),
                        clientFor(account).getVerifiedPullDomain()).isEligible())
                : accounts.stream().anyMatch(account -> pullSourceResolver.isCandidate(videoUrl, account.getId(),
                        clientFor(account).getVerifiedPullDomain())));
        String scheduledLocalPath = scheduled && !preferPull ? scheduledMediaService.persist(tenantId, companyId, videoUrl,
                uploaded ? uploadedVideo.getId() : null, uploaded ? uploadedVideo.getMimeType() : null) : null;
        registerScheduledMediaRollbackCleanup(scheduledLocalPath);
        TkTiktokPublishTaskDO publishTask = TkTiktokPublishTaskDO.builder()
                .businessTraceId(businessTraceId)
                .companyId(companyId)
                .generationTaskId(uploaded ? null : generationTask.getId())
                .uploadedVideoId(uploaded && !photo ? uploadedVideo.getId() : null)
                .mediaType(photo ? "PHOTO" : "VIDEO")
                .photoUrls(reqVO.getPhotoUrls())
                .photoCoverIndex(reqVO.getPhotoCoverIndex())
                .autoAddMusic(photo && Boolean.TRUE.equals(reqVO.getAutoAddMusic()))
                .sourceType(uploaded ? SOURCE_UPLOADED : SOURCE_GENERATED)
                .title(StrUtil.blankToDefault(reqVO.getTitle(), StrUtil.blankToDefault(defaultTitle, "TikTok 视频发布")))
                .caption(reqVO.getCaption())
                .videoUrl(videoUrl)
                .transferPolicy(preferPull ? "OSS_PULL_V1" : "FILE_UPLOAD")
                .coverUrl(photo ? JsonUtils.parseArray(reqVO.getPhotoUrls(), String.class).get(reqVO.getPhotoCoverIndex())
                        : uploaded ? uploadedVideo.getCoverUrl() : null)
                .coverTimestampMs(reqVO.getCoverTimestampMs())
                .postMode(postMode)
                .privacyLevel(reqVO.getPrivacyLevel())
                .accountCount(accounts.size())
                .successCount(0)
                .failedCount(0)
                .pendingCount(accounts.size())
                .status(scheduled ? STATUS_SCHEDULED : STATUS_PENDING)
                .scheduledAt(scheduledAt)
                .scheduleStatus(scheduled ? STATUS_SCHEDULED : null)
                .scheduleVersion(scheduled ? 0 : null)
                .scheduledLocalPath(scheduledLocalPath)
                .scheduledMediaStatus(scheduled ? "READY" : null)
                .build();
        publishTask.setTenantId(tenantId);
        publishTaskMapper.insert(publishTask);
        businessLogService.info(businessTraceId, "TIKTOK_PUBLISH", publishTask.getId(), "CREATE", publishTask.getStatus(),
                StrUtil.format("创建 TikTok 发布任务：{} 个账号", accounts.size()), publishTask);

        for (TkTiktokAccountDO account : accounts) {
            TkTiktokPublishDetailDO detail = TkTiktokPublishDetailDO.builder()
                    .businessTraceId(businessTraceId)
                    .companyId(companyId)
                    .publishTaskId(publishTask.getId())
                    .generationTaskId(uploaded ? null : generationTask.getId())
                    .uploadedVideoId(uploaded && !photo ? uploadedVideo.getId() : null)
                    .sourceType(uploaded ? SOURCE_UPLOADED : SOURCE_GENERATED)
                    .accountId(account.getId())
                    .channelId(TkTiktokChannelService.stored(account.getChannelId()))
                    .accountDisplayName(StrUtil.blankToDefault(account.getDisplayName(), account.getUsername()))
                    .status(scheduled ? STATUS_SCHEDULED : STATUS_PENDING)
                    .tiktokStatus(scheduled ? STATUS_SCHEDULED : "LOCAL_PENDING")
                    .postMode(postMode)
                    .privacyLevel(StrUtil.blankToDefault(reqVO.getPrivacyLevel(), account.getDefaultPrivacyLevel()))
                    .coverUrl(publishTask.getCoverUrl())
                    .coverTimestampMs(reqVO.getCoverTimestampMs())
                    .allowComment(defaultBool(reqVO.getAllowComment(), account.getAllowComment(), true))
                    .allowDuet(defaultBool(reqVO.getAllowDuet(), account.getAllowDuet(), false))
                    .allowStitch(defaultBool(reqVO.getAllowStitch(), account.getAllowStitch(), false))
                    .commercialContent(defaultBool(reqVO.getCommercialContent(), account.getCommercialContent(), false))
                    .brandContent(defaultBool(reqVO.getBrandContent(), account.getBrandContent(), false))
                    .aigcContent(defaultBool(reqVO.getAigcContent(), account.getAigcContent(), true))
                    .retryCount(0)
                    .linkRetryCount(0)
                    .publicPostCount(0)
                    .build();
            detail.setTenantId(tenantId);
            publishDetailMapper.insert(detail);
        }
        if (!scheduled) {
            refreshTaskSummary(publishTask.getId());
            submitPublishTaskAfterCommit(tenantId, publishTask.getId());
        }
        return publishTask.getId();
    }

    private List<TkTiktokAccountDO> resolveAccounts(TkTiktokPublishCreateReqVO reqVO) {
        LinkedHashSet<Long> accountIds = new LinkedHashSet<>();
        if (CollUtil.isNotEmpty(reqVO.getAccountIds())) {
            accountIds.addAll(reqVO.getAccountIds());
        }
        if (CollUtil.isNotEmpty(reqVO.getGroupIds())) {
            for (List<Long> ids : groupService.getGroupAccountIdMap(reqVO.getGroupIds()).values()) {
                accountIds.addAll(ids);
            }
        }
        List<TkTiktokAccountDO> accounts = accountService.getReadableAccounts(accountIds);
        Map<Long, TkTiktokAccountDO> accountMap = accounts.stream()
                .collect(Collectors.toMap(TkTiktokAccountDO::getId, account -> account));
        return accountIds.stream().map(accountMap::get).filter(Objects::nonNull).collect(Collectors.toList());
    }

    private void processDetail(TkTiktokPublishDetailDO detail) {
        if (StrUtil.isNotBlank(detail.getPublishId()) || "INIT_IN_FLIGHT".equals(detail.getInitPhase())
                || "RECOVERY_REQUIRED".equals(detail.getInitPhase())) {
            return;
        }
        if (!claimPendingDetail(detail)) {
            return;
        }
        TkTiktokAccountDO account = accountMapper.selectById(detail.getAccountId());
        TkTiktokPublishTaskDO publishTask = publishTaskMapper.selectById(detail.getPublishTaskId());
        TkGenerationTaskDO generationTask = detail.getGenerationTaskId() == null
                ? null : generationTaskMapper.selectById(detail.getGenerationTaskId());
        String videoUrl = publishTask == null ? null : StrUtil.blankToDefault(
                publishTask.getScheduledLocalPath(), publishTask.getVideoUrl());
        if (StrUtil.isBlank(videoUrl) && generationTask != null) {
            videoUrl = generationTask.getOutputUrl();
        }
        if (account == null) {
            failDetail(detail, "TikTok 账号不存在");
            return;
        }
        if (!"AUTHORIZED".equals(account.getAuthStatus())) {
            failDetail(detail, "TikTok 账号未授权，请重新授权账号");
            return;
        }
        boolean photo = publishTask != null && isPhoto(publishTask.getMediaType());
        if (publishTask == null || (!photo && StrUtil.isBlank(videoUrl))) {
            failDetail(detail, "生成视频不存在或没有输出文件");
            return;
        }
        if (!channelMatches(detail, account)) {
            failDetail(detail, "TikTok 账号未授权，请重新授权账号");
            return;
        }
        TkTiktokApiClient client = clientFor(account);
        if (!client.isConfigured()) {
            failDetail(detail, "请先配置 TIKTOK/client-key 与 client-secret 后再发布");
            return;
        }
        TkTiktokPublishMediaDO uploadedVideo = detail.getUploadedVideoId() == null
                ? null : publishMediaMapper.selectById(detail.getUploadedVideoId());
        String videoMimeType = photo ? null : uploadedVideo == null
                ? inferVideoMimeType(videoUrl) : uploadedVideo.getMimeType();
        UploadSource uploadSource = null;
        String durablePublishId = null;
        try {
            TkTiktokApiClient.CreatorInfo creatorInfo = null;
            // Photo inbox uploads require video.upload, while creator info requires video.publish.
            if (!photo || !"UPLOAD_TO_INBOX".equals(detail.getPostMode())) {
                creatorInfo = queryCreatorInfoWithRetry(account.getId());
                if (!creatorInfo.isSuccess()) {
                    failDetail(detail, creatorInfo.getFailReason());
                    return;
                }
            }
            String policy = publishTask.getTransferPolicy();
            if (dualBucketEnabled()) {
                detail.setTiktokStatus("PREPARING_MEDIA");
                publishDetailMapper.update(null, executionFence(detail, null)
                        .eq(TkTiktokPublishDetailDO::getStatus, STATUS_PROCESSING)
                        .isNull(TkTiktokPublishDetailDO::getPublishId)
                        .set(TkTiktokPublishDetailDO::getTiktokStatus, "PREPARING_MEDIA"));
            }
            Map<String, Object> payload;
            if (photo) {
                List<String> storedUrls = JsonUtils.parseArray(publishTask.getPhotoUrls(), String.class);
                // Validate persisted tasks as well, before any network request or init fence.
                TkTiktokApiClient.buildPhotoPostPayload(publishTask.getTitle(), publishTask.getCaption(), storedUrls,
                        publishTask.getPhotoCoverIndex() == null ? 0 : publishTask.getPhotoCoverIndex());
                List<String> pullUrls = new ArrayList<>();
                uploadSource = UploadSource.pullFromUrl("image/jpeg");
                for (String storedUrl : storedUrls) {
                    if (dualBucketEnabled()) storedUrl = filePreparationService.prepareOwned(storedUrl,
                            publishTask.getTenantId(), publishTask.getCompanyId());
                    TkTiktokPullSourceResolver.PullDecision decision = pullSourceResolver.resolvePhoto(
                            storedUrl, account.getId(), client.getVerifiedPullDomain());
                    if (!decision.isEligible()) throw new IllegalArgumentException("图片公开拉取校验失败：" + decision.getReasonCode());
                    pullUrls.add(decision.getPullUrl());
                    uploadSource.videoSize += decision.getFileSize();
                }
                uploadSource.pullUrl = pullUrls.get(0);
                payload = buildPhotoPublishPayload(publishTask, detail, pullUrls, creatorInfo);
            } else {
                uploadSource = dualBucketEnabled()
                        ? resolvePreparedSource(publishTask.getVideoUrl(), videoMimeType, account.getId(), publishTask.getTenantId(), publishTask.getCompanyId())
                        : StrUtil.isBlank(policy) || "LEGACY".equals(policy)
                        ? resolveLegacyUploadSource(mediaUploadService == null ? videoUrl : mediaUploadService.refreshReadUrl(videoUrl),
                                videoMimeType, true, client.getVerifiedPullDomain())
                        : resolveUploadSource(videoUrl, videoMimeType, account.getId(), "OSS_PULL_V1".equals(policy));
                payload = buildPublishPayload(detail, publishTask.getTitle(), publishTask.getCaption(), videoUrl, uploadSource, creatorInfo);
            }
            if (!acquireBudget(account.getId(), true)) {
                publishDetailMapper.update(null, executionFence(detail, null)
                        .eq(TkTiktokPublishDetailDO::getStatus, STATUS_PROCESSING)
                        .isNull(TkTiktokPublishDetailDO::getInitPhase)
                        .set(TkTiktokPublishDetailDO::getStatus, STATUS_PENDING));
                detail.setStatus(STATUS_PENDING);
                uploadSource.cleanup();
                return;
            }
            detail.setTransferSource(uploadSource.isPullFromUrl() ? "PULL_FROM_URL" : "FILE_UPLOAD");
            detail.setSourceFileSize(uploadSource.getVideoSize());
            detail.setPullUrlCipher(uploadSource.isPullFromUrl() ? secretCipher.encrypt(uploadSource.pullUrl) : null);
            detail.setInitStartedAt(LocalDateTime.now());
            int initClaimed = publishDetailMapper.update(null, executionFence(detail, null)
                    .eq(TkTiktokPublishDetailDO::getStatus, STATUS_PROCESSING)
                    .isNull(TkTiktokPublishDetailDO::getPublishId)
                    .isNull(TkTiktokPublishDetailDO::getInitPhase)
                    .set(TkTiktokPublishDetailDO::getTransferSource, detail.getTransferSource())
                    .set(TkTiktokPublishDetailDO::getSourceFileSize, detail.getSourceFileSize())
                    .set(TkTiktokPublishDetailDO::getPullUrlCipher, detail.getPullUrlCipher())
                    .set(TkTiktokPublishDetailDO::getInitStartedAt, detail.getInitStartedAt())
                    .set(TkTiktokPublishDetailDO::getInitPhase, "INIT_IN_FLIGHT"));
            if (initClaimed != 1) {
                uploadSource.cleanup();
                return;
            }
            detail.setInitPhase("INIT_IN_FLIGHT");
            try {
                TkTiktokApiClient.PublishResult result = photo
                        ? initPhotoPostWithRetry(account.getId(), payload)
                        : initVideoPostWithRetry(account.getId(), detail.getPostMode(), payload);
                if (!result.isSuccess()) {
                    if (isDefinitiveInitRejection(result.getErrorCode())) {
                        detail.setInitPhase("INIT_REJECTED");
                        failDetail(detail, result.getFailReason());
                    } else {
                        markInitRecovery(detail);
                    }
                    return;
                }
                if (StrUtil.isBlank(result.getPublishId())) {
                    markInitRecovery(detail);
                    return;
                }
                persistInitializedPublish(detail, result);
                durablePublishId = result.getPublishId();
                if (uploadSource.getVideoFile() != null) {
                    if (StrUtil.isBlank(result.getUploadUrl())) {
                        failDetail(detail, "TikTok 未返回文件上传地址");
                        return;
                    }
                    apiClient.uploadVideoChunks(result.getUploadUrl(), uploadSource.getVideoFile(), uploadSource.getMimeType());
                }
                detail.setPublishId(result.getPublishId());
                detail.setTiktokStatus(uploadSource.isPullFromUrl() ? "PROCESSING_DOWNLOAD" : "PROCESSING");
                detail.setStatus(STATUS_PROCESSING);
                detail.setFailReason(null);
                detail.setLastSyncTime(LocalDateTime.now());
                if (updateDetailClearingFailReason(detail) != 1) {
                    return;
                }
                account.setLastPublishTime(LocalDateTime.now());
                accountMapper.updateById(account);
                businessLogService.info(detail.getBusinessTraceId(), "TIKTOK_PUBLISH", detail.getPublishTaskId(), "DETAIL_PROCESSING", STATUS_PROCESSING,
                        StrUtil.format("账号 {} 发布任务已提交", detail.getAccountDisplayName()), detail);
            } finally {
                uploadSource.cleanup();
            }
        } catch (Exception ex) {
            if (StrUtil.isNotBlank(detail.getPublishId()) && isUploadFailure(ex)) {
                if (reconcileExpiredUpload(detail, account.getId(), ex,
                        uploadSource == null ? null : uploadSource.getVideoSize())) {
                    return;
                }
                markUploadPending(detail, ex);
                return;
            }
            if ("INIT_IN_FLIGHT".equals(detail.getInitPhase()) || StrUtil.isNotBlank(detail.getPublishId())) {
                markInitRecovery(detail, durablePublishId);
                return;
            }
            failDetail(detail, "TikTok 发布调用失败：" + ex.getMessage());
        }
    }

    private void persistInitializedPublish(TkTiktokPublishDetailDO detail,
                                           TkTiktokApiClient.PublishResult result) {
        detail.setPublishId(result.getPublishId());
        detail.setInitPhase("INIT_CONFIRMED");
        detail.setNextPollTime(LocalDateTime.now().plusSeconds(10));
        detail.setTiktokStatus("PULL_FROM_URL".equals(detail.getTransferSource()) ? "PROCESSING_DOWNLOAD"
                : StrUtil.isBlank(result.getPublishId()) ? "SEND_TO_USER_INBOX" : TIKTOK_STATUS_UPLOAD_PENDING);
        detail.setStatus(STATUS_PROCESSING);
        detail.setFailReason(null);
        detail.setLastSyncTime(LocalDateTime.now());
        if (updateDetailClearingFailReason(detail, null) != 1) {
            throw new IllegalStateException("TikTok publish_id persistence failed");
        }
    }

    private com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<TkTiktokPublishDetailDO> executionFence(
            TkTiktokPublishDetailDO detail, String expectedPublishId) {
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<TkTiktokPublishDetailDO> wrapper =
                Wrappers.lambdaUpdate(TkTiktokPublishDetailDO.class)
                        .eq(TkTiktokPublishDetailDO::getId, detail.getId());
        int retry = detail.getRetryCount() == null ? 0 : detail.getRetryCount();
        if (retry == 0) {
            wrapper.and(w -> w.isNull(TkTiktokPublishDetailDO::getRetryCount)
                    .or().eq(TkTiktokPublishDetailDO::getRetryCount, 0));
        } else {
            wrapper.eq(TkTiktokPublishDetailDO::getRetryCount, retry);
        }
        if (expectedPublishId == null) {
            wrapper.isNull(TkTiktokPublishDetailDO::getPublishId);
        } else {
            wrapper.eq(TkTiktokPublishDetailDO::getPublishId, expectedPublishId);
        }
        return wrapper;
    }

    private int updateActiveDetail(TkTiktokPublishDetailDO detail) {
        return updateActiveDetail(detail, detail.getPublishId());
    }

    private int updateActiveDetail(TkTiktokPublishDetailDO detail, String expectedPublishId) {
        return publishDetailMapper.update(detail, executionFence(detail, expectedPublishId)
                .in(TkTiktokPublishDetailDO::getStatus, STATUS_PENDING, STATUS_PROCESSING));
    }

    private static boolean isDefinitiveInitRejection(String errorCode) {
        return StrUtil.equalsAny(errorCode, "access_token_invalid", "scope_not_authorized", "invalid_param",
                "spam_risk_too_many_posts", "spam_risk_user_banned_from_posting", "reached_active_user_cap",
                "unaudited_client_can_only_post_to_private_accounts", "url_ownership_unverified",
                "privacy_level_option_mismatch", "spam_risk_too_many_pending_share", "rate_limit_exceeded",
                "app_version_check_failed");
    }

    private void markInitRecovery(TkTiktokPublishDetailDO detail) {
        markInitRecovery(detail, detail.getPublishId());
    }

    private void markInitRecovery(TkTiktokPublishDetailDO detail, String expectedPublishId) {
        detail.setNextPollTime(LocalDateTime.now().plusSeconds(60));
        detail.setInitPhase("RECOVERY_REQUIRED");
        detail.setStatus(STATUS_PROCESSING);
        detail.setTiktokStatus("RECOVERY_REQUIRED");
        detail.setFailReason("TikTok 初始化结果待核查，禁止重复提交");
        updateActiveDetail(detail, expectedPublishId);
    }

    private boolean acquireBudget(Long accountId, boolean init) {
        if (requestBudget == null) {
            return true;
        }
        TkTiktokAccountDO account = accountMapper.selectById(accountId);
        return account != null && (init
                ? requestBudget.tryAcquireInit(clientFor(account).getClientKey(), account.getOpenId())
                : requestBudget.tryAcquireStatus(clientFor(account).getClientKey(), account.getOpenId()));
    }

    private boolean channelMatches(TkTiktokPublishDetailDO detail, TkTiktokAccountDO account) {
        return TkTiktokChannelService.stored(detail.getChannelId()).equals(TkTiktokChannelService.stored(account.getChannelId()));
    }

    private TkTiktokApiClient clientFor(TkTiktokAccountDO account) {
        return TkTiktokChannelService.client(apiClient, account == null ? null : account.getChannelId());
    }

    private boolean isUploadFailure(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof TkTiktokApiClient.UploadException
                    && ((TkTiktokApiClient.UploadException) current).isRecoverable()) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    static boolean isConfirmedExpiredUpload(TkTiktokApiClient.UploadException uploadError,
                                            TkTiktokApiClient.PostStatusResult status,
                                            long fileSize) {
        return uploadError != null && uploadError.isUploadUrlExpired()
                && status != null && status.isSuccess()
                && StrUtil.equals(status.getStatus(), "PROCESSING_UPLOAD")
                && status.getUploadedBytes() != null
                && status.getUploadedBytes() >= 0
                && status.getUploadedBytes() < fileSize;
    }

    private boolean reconcileExpiredUpload(TkTiktokPublishDetailDO detail, Long accountId,
                                           Throwable throwable, Long fileSize) {
        TkTiktokApiClient.UploadException uploadError = findUploadException(throwable);
        if (uploadError == null || !uploadError.isUploadUrlExpired() || fileSize == null || fileSize <= 0) {
            return false;
        }
        try {
            TkTiktokApiClient.PostStatusResult status = fetchPostStatusWithRetry(accountId, detail.getPublishId());
            if (!status.isSuccess()) return false;
            if (isConfirmedExpiredUpload(uploadError, status, fileSize)) {
                failExpiredUpload(detail, status.getUploadedBytes(), fileSize);
                return true;
            }
            applyPostStatusResult(detail, accountId, status);
            return true;
        } catch (Exception statusError) {
            log.warn("[reconcileExpiredUpload][detailId({}) TikTok 状态查询失败]", detail.getId(), statusError);
            return false;
        }
    }

    private TkTiktokApiClient.UploadException findUploadException(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof TkTiktokApiClient.UploadException) {
                return (TkTiktokApiClient.UploadException) current;
            }
            current = current.getCause();
        }
        return null;
    }

    private void failExpiredUpload(TkTiktokPublishDetailDO detail, long uploadedBytes, long fileSize) {
        detail.setStatus(STATUS_PROCESSING);
        detail.setInitPhase("RECOVERY_REQUIRED");
        detail.setNextPollTime(LocalDateTime.now().plusSeconds(60));
        detail.setTiktokStatus("PROCESSING_UPLOAD");
        detail.setFailReason(StrUtils.maxLength(StrUtil.format(
                "TikTok 分片上传地址已过期，上传未完成（{}/{} 字节）", uploadedBytes, fileSize), 512));
        detail.setLastSyncTime(LocalDateTime.now());
        if (updateActiveDetail(detail) != 1) {
            return;
        }
        businessLogService.error(detail.getBusinessTraceId(), "TIKTOK_PUBLISH", detail.getPublishTaskId(),
                "DETAIL_UPLOAD_EXPIRED", STATUS_PROCESSING,
                StrUtil.format("账号 {} 上传地址已过期且未完成上传", detail.getAccountDisplayName()), detail);
    }

    private void markUploadPending(TkTiktokPublishDetailDO detail, Exception ex) {
        markUploadPending(detail, "TikTok 上传阶段待平台确认：" + ex.getMessage());
    }

    private void markUploadPending(TkTiktokPublishDetailDO detail, String reason) {
        detail.setStatus(STATUS_PROCESSING);
        detail.setTiktokStatus(TIKTOK_STATUS_UPLOAD_PENDING);
        detail.setFailReason(StrUtils.maxLength(reason, 512));
        detail.setLastSyncTime(LocalDateTime.now());
        if (updateActiveDetail(detail) != 1) {
            return;
        }
        businessLogService.warn(detail.getBusinessTraceId(), "TIKTOK_PUBLISH", detail.getPublishTaskId(),
                "DETAIL_UPLOAD_PENDING", STATUS_PROCESSING,
                StrUtil.format("账号 {} 上传阶段待平台确认：{}", detail.getAccountDisplayName(), reason), detail);
    }

    private boolean claimPendingDetail(TkTiktokPublishDetailDO detail) {
        if (!STATUS_PENDING.equals(detail.getStatus())) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        int updated = publishDetailMapper.update(null, executionFence(detail, null)
                .eq(TkTiktokPublishDetailDO::getStatus, STATUS_PENDING)
                .isNull(TkTiktokPublishDetailDO::getPublishId)
                .and(wrapper -> wrapper.isNull(TkTiktokPublishDetailDO::getInitPhase)
                        .or().eq(TkTiktokPublishDetailDO::getInitPhase, "INIT_REJECTED"))
                .set(TkTiktokPublishDetailDO::getStatus, STATUS_PROCESSING)
                .set(TkTiktokPublishDetailDO::getTiktokStatus, "LOCAL_PROCESSING")
                .set(TkTiktokPublishDetailDO::getLastSyncTime, now)
                .set(TkTiktokPublishDetailDO::getFailReason, null));
        if (updated <= 0) {
            return false;
        }
        detail.setStatus(STATUS_PROCESSING);
        detail.setTiktokStatus("LOCAL_PROCESSING");
        detail.setLastSyncTime(now);
        detail.setFailReason(null);
        return true;
    }

    private void syncProcessingDetail(TkTiktokPublishDetailDO detail) {
        LocalDateTime pollNow = LocalDateTime.now();
        if (detail.getNextPollTime() == null || !detail.getNextPollTime().isAfter(pollNow)) {
            detail.setNextPollTime(TkTiktokStatusPollSchedule.nextPollTime(pollNow,
                    detail.getLastSyncTime(), detail.getNextPollTime(), detail.getId()));
        }
        if (StrUtil.isBlank(detail.getPublishId())) {
            return;
        }
        TkTiktokAccountDO account = accountMapper.selectById(detail.getAccountId());
        if (account == null) {
            markInitRecovery(detail);
            return;
        }
        if (!"AUTHORIZED".equals(account.getAuthStatus()) || !channelMatches(detail, account)) {
            markInitRecovery(detail);
            return;
        }
        try {
            TkTiktokApiClient.PostStatusResult result = fetchPostStatusWithRetry(account.getId(), detail.getPublishId());
            if (result == null || !result.isSuccess()) {
                if (isUploadPending(detail)) {
                    markUploadPending(detail, result == null ? "TikTok 状态响应为空" : result.getFailReason());
                    return;
                }
                markStatusPending(detail);
                return;
            }
            applyPostStatusResult(detail, account.getId(), result);
        } catch (Exception ex) {
            if (isUploadPending(detail)) {
                markUploadPending(detail, "TikTok 状态同步暂未确认：" + ex.getMessage());
                return;
            }
            markStatusPending(detail);
        }
    }

    private void markStatusPending(TkTiktokPublishDetailDO detail) {
        detail.setNextPollTime(LocalDateTime.now().plusSeconds(30));
        detail.setLastSyncTime(LocalDateTime.now());
        updateActiveDetail(detail);
    }

    private void applyPostStatusResult(TkTiktokPublishDetailDO detail, Long accountId,
                                       TkTiktokApiClient.PostStatusResult result) {
            String tiktokStatus = StrUtil.blankToDefault(result.getStatus(), STATUS_PROCESSING);
            if (StrUtil.isNotBlank(detail.getPublishId())) {
                detail.setInitPhase("INIT_CONFIRMED");
            }
            if ("PULL_FROM_URL".equals(detail.getTransferSource()) && result.getDownloadedBytes() != null) {
                detail.setDownloadedBytes(result.getDownloadedBytes());
            }
            detail.setTiktokStatus(tiktokStatus);
            detail.setLastSyncTime(LocalDateTime.now());
            if (isTikTokPublishSuccess(tiktokStatus)) {
                TkTiktokPublishTaskDO task = publishTaskMapper.selectById(detail.getPublishTaskId());
                if (task != null && isPhoto(task.getMediaType())) {
                    // Display API video/query does not provide photo details. The posting status is authoritative.
                    detail.setStatus(STATUS_SUCCESS);
                    detail.setFailReason(null);
                    detail.setPublicPostCount(result.getPublicPostIds() == null ? 0 : result.getPublicPostIds().size());
                    detail.setLinkCaptureStatus("NOT_SUPPORTED");
                    detail.setLinkNextRetryTime(null);
                    updateLinkMetadata(detail);
                    updateDetailClearingFailReason(detail);
                    return;
                }
                PublicLinkCaptureResult captureResult = capturePublishUrl(detail, accountId, result);
                if (shouldWaitForPublicPost(detail, result)) {
                    if (scheduleLinkRetry(detail, null)) {
                        detail.setStatus(STATUS_PROCESSING);
                        detail.setFailReason(null);
                        updateActiveDetail(detail);
                        return;
                    }
                }
                if (captureResult.isRetryable()
                        && !LINK_FAILED.equals(detail.getLinkCaptureStatus())
                        && scheduleLinkRetry(detail, captureResult.getFailReason())) {
                    detail.setStatus(STATUS_PROCESSING);
                    detail.setFailReason(null);
                    updateActiveDetail(detail);
                    return;
                }
                detail.setLinkCaptureStatus(captureResult.isPermissionRequired()
                        ? LINK_PERMISSION_REQUIRED
                        : captureResult.isAvailable() ? LINK_AVAILABLE : LINK_FAILED);
                detail.setLinkLastError(captureResult.getFailReason());
                detail.setLinkNextRetryTime(null);
                detail.setStatus(STATUS_SUCCESS);
                detail.setFailReason(null);
                updateLinkMetadata(detail);
                updateDetailClearingFailReason(detail);
            } else if (isTikTokPublishFailed(tiktokStatus)) {
                detail.setInitPhase("REMOTE_FAILED");
                failDetail(detail, StrUtil.blankToDefault(result.getFailReason(), "TikTok 发布失败：" + tiktokStatus));
            } else {
                updateActiveDetail(detail);
            }
    }

    private boolean shouldWaitForPublicPost(TkTiktokPublishDetailDO detail,
                                             TkTiktokApiClient.PostStatusResult statusResult) {
        return StrUtil.equalsIgnoreCase(statusResult.getStatus(), "PUBLISH_COMPLETE")
                && StrUtil.equalsIgnoreCase(detail.getPrivacyLevel(), "PUBLIC_TO_EVERYONE")
                && StrUtil.isBlank(detail.getPublishUrl())
                && CollUtil.isEmpty(statusResult.getPublicPostIds());
    }

    private boolean scheduleLinkRetry(TkTiktokPublishDetailDO detail, String failReason) {
        int retryCount = detail.getLinkRetryCount() == null ? 0 : detail.getLinkRetryCount();
        if (retryCount >= MAX_LINK_CAPTURE_RETRIES) {
            detail.setLinkCaptureStatus(LINK_FAILED);
            detail.setLinkLastError(StrUtils.maxLength(failReason, 512));
            detail.setLinkNextRetryTime(null);
            return false;
        }
        detail.setLinkRetryCount(retryCount + 1);
        detail.setLinkCaptureStatus(LINK_WAITING_PUBLIC_REVIEW);
        detail.setLinkLastError(StrUtils.maxLength(failReason, 512));
        detail.setLinkNextRetryTime(LocalDateTime.now().plusMinutes(2L));
        return true;
    }

    private PublicLinkCaptureResult capturePublishUrl(TkTiktokPublishDetailDO detail, Long accountId,
                                                      TkTiktokApiClient.PostStatusResult statusResult) {
        if (StrUtil.isNotBlank(detail.getPublishUrl())) {
            return PublicLinkCaptureResult.available();
        }
        if (CollUtil.isEmpty(statusResult.getPublicPostIds())) {
            return PublicLinkCaptureResult.retryable(null);
        }
        List<String> publicPostIds = statusResult.getPublicPostIds().stream()
                .filter(StrUtil::isNotBlank)
                .distinct()
                .collect(Collectors.toList());
        if (CollUtil.isEmpty(publicPostIds)) {
            return PublicLinkCaptureResult.retryable(null);
        }
        List<TkTiktokApiClient.VideoInfo> videos = new ArrayList<>();
        try {
            for (int start = 0; start < publicPostIds.size(); start += 20) {
                List<String> batch = publicPostIds.subList(start, Math.min(start + 20, publicPostIds.size()));
                TkTiktokApiClient.VideoQueryResult videoResult = queryVideoShareUrlWithRetry(accountId, batch);
                if (!videoResult.isSuccess()) {
                    if ("scope_not_authorized".equals(videoResult.getErrorCode())) {
                        return PublicLinkCaptureResult.permissionRequired(videoResult.getFailReason());
                    }
                    return PublicLinkCaptureResult.retryable(videoResult.getFailReason());
                }
                videos.addAll(videoResult.getVideos());
            }
            LocalDateTime now = LocalDateTime.now();
            int videoCount = 0;
            for (TkTiktokApiClient.VideoInfo video : videos) {
                if (StrUtil.isNotBlank(video.getId())) {
                    persistPublicPost(detail, video, now);
                    videoCount++;
                }
                if (StrUtil.isBlank(detail.getPublishUrl()) && StrUtil.isNotBlank(video.getShareUrl())) {
                    detail.setPublishUrl(video.getShareUrl());
                    detail.setPublishUrlRegisteredTime(now);
                }
            }
            detail.setPublicPostCount(Math.max(videoCount, publicPostIds.size()));
            if (StrUtil.isNotBlank(detail.getPublishUrl())) {
                detail.setLinkCaptureStatus(LINK_AVAILABLE);
                detail.setLinkLastError(null);
                detail.setLinkRetryCount(0);
                return PublicLinkCaptureResult.available();
            }
            return PublicLinkCaptureResult.retryable("TikTok 视频详情未返回 share_url");
        } catch (Exception ex) {
            log.warn("[capturePublishUrl][detailId({}) TikTok 公开视频链接获取异常]", detail.getId(), ex);
            return PublicLinkCaptureResult.retryable("TikTok 公开视频链接获取异常：" + ex.getMessage());
        }
    }

    private void persistPublicPost(TkTiktokPublishDetailDO detail, TkTiktokApiClient.VideoInfo video,
                                   LocalDateTime now) {
        if (publishPostMapper == null) {
            return;
        }
        TkTiktokPublishPostDO post = publishPostMapper.selectByDetailIdAndPublicPostId(
                detail.getId(), video.getId());
        if (post == null) {
            post = new TkTiktokPublishPostDO();
            post.setTenantId(detail.getTenantId());
            post.setCompanyId(detail.getCompanyId());
            post.setPublishDetailId(detail.getId());
            post.setPublishTaskId(detail.getPublishTaskId());
            post.setAccountId(detail.getAccountId());
            post.setPublishId(detail.getPublishId());
            post.setPublicPostId(video.getId());
            post.setFirstSeenTime(now);
        }
        post.setShareUrl(video.getShareUrl());
        post.setEmbedLink(video.getEmbedLink());
        post.setEmbedHtml(video.getEmbedHtml());
        post.setTitle(video.getTitle());
        post.setVideoDescription(video.getVideoDescription());
        post.setVideoCreateTime(video.getCreateTime());
        post.setDuration(video.getDuration());
        post.setWidth(video.getWidth());
        post.setHeight(video.getHeight());
        post.setCoverUrl(video.getCoverImageUrl());
        post.setStatus("PUBLICLY_AVAILABLE");
        post.setFailReason(null);
        post.setLastSyncTime(now);
        if (post.getId() == null) {
            publishPostMapper.insert(post);
        } else {
            publishPostMapper.updateById(post);
        }
    }

    private static class PublicLinkCaptureResult {
        private final boolean available;
        private final boolean retryable;
        private final boolean permissionRequired;
        private final String failReason;

        private PublicLinkCaptureResult(boolean available, boolean retryable, boolean permissionRequired,
                                        String failReason) {
            this.available = available;
            this.retryable = retryable;
            this.permissionRequired = permissionRequired;
            this.failReason = failReason;
        }

        static PublicLinkCaptureResult available() {
            return new PublicLinkCaptureResult(true, false, false, null);
        }

        static PublicLinkCaptureResult retryable(String failReason) {
            return new PublicLinkCaptureResult(false, true, false, failReason);
        }

        static PublicLinkCaptureResult permissionRequired(String failReason) {
            return new PublicLinkCaptureResult(false, false, true, failReason);
        }

        boolean isAvailable() {
            return available;
        }

        boolean isRetryable() {
            return retryable;
        }

        boolean isPermissionRequired() {
            return permissionRequired;
        }

        String getFailReason() {
            return failReason;
        }
    }

    private boolean isUploadPending(TkTiktokPublishDetailDO detail) {
        return StrUtil.equals(detail.getTiktokStatus(), TIKTOK_STATUS_UPLOAD_PENDING)
                && StrUtil.isNotBlank(detail.getPublishId());
    }

    private Set<Long> syncStaleProcessingDetails(List<TkTiktokPublishDetailDO> details) {
        if (CollUtil.isEmpty(details)) {
            return Collections.emptySet();
        }
        LocalDateTime deadline = getStatusSyncDeadline();
        List<TkTiktokPublishDetailDO> staleDetails = details.stream()
                .filter(detail -> STATUS_PROCESSING.equals(detail.getStatus()))
                .filter(detail -> StrUtil.isNotBlank(detail.getPublishId()))
                .filter(detail -> detail.getLastSyncTime() == null || !detail.getLastSyncTime().isAfter(deadline))
                .collect(Collectors.toList());
        return syncProcessingDetails(staleDetails);
    }

    private Set<Long> syncProcessingDetails(List<TkTiktokPublishDetailDO> details) {
        if (CollUtil.isEmpty(details)) {
            return Collections.emptySet();
        }
        Set<Long> taskIds = new HashSet<>();
        for (TkTiktokPublishDetailDO detail : details) {
            syncProcessingDetail(detail);
            if (detail.getPublishTaskId() != null) {
                taskIds.add(detail.getPublishTaskId());
            }
        }
        taskIds.forEach(this::refreshTaskSummary);
        return taskIds;
    }

    private void submitPublishTaskAfterCommit(Long tenantId, Long publishTaskId) {
        Runnable submitTask = () -> submitPublishTask(tenantId, publishTaskId);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submitTask.run();
                }
            });
            return;
        }
        submitTask.run();
    }

    private boolean submitPublishTask(Long tenantId, Long publishTaskId) {
        if (!queuedPublishTaskIds.add(publishTaskId)) {
            return false;
        }
        try {
            retryExecutorService.submit(() -> TenantUtils.execute(tenantId,
                    () -> processPublishTask(publishTaskId)));
            return true;
        } catch (RuntimeException ex) {
            queuedPublishTaskIds.remove(publishTaskId);
            throw ex;
        }
    }

    private void processPublishTask(Long publishTaskId) {
        try {
            List<TkTiktokPublishDetailDO> details = publishDetailMapper.selectListByTaskId(publishTaskId);
            for (TkTiktokPublishDetailDO detail : details) {
                if (STATUS_PENDING.equals(detail.getStatus())) {
                    processDetail(detail);
                }
            }
        } finally {
            try {
                refreshTaskSummary(publishTaskId);
            } finally {
                queuedPublishTaskIds.remove(publishTaskId);
            }
        }
    }

    private void submitRetryAfterCommit(Long tenantId, Long detailId, Long publishTaskId) {
        Runnable submitTask = () -> retryExecutorService.submit(
                () -> TenantUtils.execute(tenantId, () -> processRetryDetail(detailId, publishTaskId)));
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submitTask.run();
                }
            });
            return;
        }
        submitTask.run();
    }

    private void processRetryDetail(Long detailId, Long publishTaskId) {
        TkTiktokPublishDetailDO detail = null;
        try {
            detail = publishDetailMapper.selectById(detailId);
            if (detail == null || !STATUS_PENDING.equals(detail.getStatus())) {
                return;
            }
            processDetail(detail);
        } catch (Exception ex) {
            log.error("[processRetryDetail][detailId({}) TikTok 发布重试失败]", detailId, ex);
            if (detail != null) {
                failDetail(detail, "TikTok 发布重试失败：" + ex.getMessage());
            }
        } finally {
            refreshTaskSummary(publishTaskId);
        }
    }

    private LocalDateTime getStatusSyncDeadline() {
        return LocalDateTime.now().minusMinutes(STATUS_SYNC_INTERVAL_MINUTES);
    }

    private boolean isTikTokPublishSuccess(String tiktokStatus) {
        return StrUtil.equalsAnyIgnoreCase(tiktokStatus, "PUBLISH_COMPLETE", "SUCCESS", "SEND_TO_USER_INBOX");
    }

    private boolean isTikTokPublishFailed(String tiktokStatus) {
        return StrUtil.containsIgnoreCase(tiktokStatus, "FAIL") || StrUtil.containsIgnoreCase(tiktokStatus, "REJECT");
    }

    private int updateLinkMetadata(TkTiktokPublishDetailDO detail) {
        return publishDetailMapper.update(null, executionFence(detail, detail.getPublishId())
                .set(TkTiktokPublishDetailDO::getPublishUrl, detail.getPublishUrl())
                .set(TkTiktokPublishDetailDO::getPublishUrlRegisteredTime, detail.getPublishUrlRegisteredTime())
                .set(TkTiktokPublishDetailDO::getLinkCaptureStatus, detail.getLinkCaptureStatus())
                .set(TkTiktokPublishDetailDO::getLinkRetryCount, detail.getLinkRetryCount())
                .set(TkTiktokPublishDetailDO::getLinkNextRetryTime, detail.getLinkNextRetryTime())
                .set(TkTiktokPublishDetailDO::getLinkLastError, detail.getLinkLastError()));
    }

    private int updateDetailClearingFailReason(TkTiktokPublishDetailDO detail) {
        return updateDetailClearingFailReason(detail, detail.getPublishId());
    }

    private int updateDetailClearingFailReason(TkTiktokPublishDetailDO detail, String expectedPublishId) {
        return publishDetailMapper.update(null, executionFence(detail, expectedPublishId)
                .in(TkTiktokPublishDetailDO::getStatus, STATUS_PENDING, STATUS_PROCESSING)
                .set(TkTiktokPublishDetailDO::getStatus, detail.getStatus())
                .set(TkTiktokPublishDetailDO::getTiktokStatus, detail.getTiktokStatus())
                .set(TkTiktokPublishDetailDO::getInitPhase, detail.getInitPhase())
                .set(TkTiktokPublishDetailDO::getNextPollTime, detail.getNextPollTime())
                .set(TkTiktokPublishDetailDO::getDownloadedBytes, detail.getDownloadedBytes())
                .set(TkTiktokPublishDetailDO::getPublishId, detail.getPublishId())
                .set(TkTiktokPublishDetailDO::getPublishUrl, detail.getPublishUrl())
                .set(TkTiktokPublishDetailDO::getPublishUrlRegisteredTime, detail.getPublishUrlRegisteredTime())
                .set(TkTiktokPublishDetailDO::getRetryCount, detail.getRetryCount())
                .set(TkTiktokPublishDetailDO::getLastSyncTime, detail.getLastSyncTime())
                .set(TkTiktokPublishDetailDO::getLinkCaptureStatus, detail.getLinkCaptureStatus())
                .set(TkTiktokPublishDetailDO::getLinkRetryCount,
                        detail.getLinkRetryCount() == null ? 0 : detail.getLinkRetryCount())
                .set(TkTiktokPublishDetailDO::getLinkNextRetryTime, detail.getLinkNextRetryTime())
                .set(TkTiktokPublishDetailDO::getLinkLastError, detail.getLinkLastError())
                .set(TkTiktokPublishDetailDO::getPublicPostCount,
                        detail.getPublicPostCount() == null ? 0 : detail.getPublicPostCount())
                .set(TkTiktokPublishDetailDO::getFailReason, null));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildPhotoPublishPayload(TkTiktokPublishTaskDO task, TkTiktokPublishDetailDO detail,
                                                         List<String> urls, TkTiktokApiClient.CreatorInfo creatorInfo) {
        Map<String, Object> payload = TkTiktokApiClient.buildPhotoPostPayload(task.getTitle(), task.getCaption(), urls,
                task.getPhotoCoverIndex() == null ? 0 : task.getPhotoCoverIndex());
        Map<String, Object> postInfo = (Map<String, Object>) payload.get("post_info");
        boolean inbox = "UPLOAD_TO_INBOX".equals(detail.getPostMode());
        payload.put("post_mode", inbox ? "MEDIA_UPLOAD" : "DIRECT_POST");
        payload.put("is_aigc", Boolean.TRUE.equals(detail.getAigcContent()));
        if (!inbox) {
            String privacy = StrUtil.blankToDefault(detail.getPrivacyLevel(), "SELF_ONLY");
            if (CollUtil.isNotEmpty(creatorInfo.getPrivacyLevelOptions()) && !creatorInfo.getPrivacyLevelOptions().contains(privacy)) {
                throw new IllegalArgumentException("所选隐私设置不在此 TikTok 账号允许的范围内，请重新选择");
            }
            postInfo.put("privacy_level", privacy);
            postInfo.put("disable_comment", creatorInfo.isCommentDisabled() || !Boolean.TRUE.equals(detail.getAllowComment()));
            postInfo.put("auto_add_music", Boolean.TRUE.equals(task.getAutoAddMusic()));
            postInfo.put("brand_content_toggle", Boolean.TRUE.equals(detail.getBrandContent()));
            postInfo.put("brand_organic_toggle", Boolean.TRUE.equals(detail.getCommercialContent()));
        }
        return payload;
    }

    private Map<String, Object> buildPublishPayload(TkTiktokPublishDetailDO detail, String title, String caption, String videoUrl,
                                                    UploadSource uploadSource,
                                                    TkTiktokApiClient.CreatorInfo creatorInfo) {
        Map<String, Object> postInfo = new LinkedHashMap<>();
        String publishText = StrUtil.blankToDefault(title, "TikTok 视频发布");
        if (StrUtil.isNotBlank(caption) && !StrUtil.equals(caption, title)) {
            publishText = publishText + "\n" + caption;
        }
        postInfo.put("title", publishText);
        postInfo.put("privacy_level", resolvePrivacyLevel(detail.getPrivacyLevel(), creatorInfo));
        postInfo.put("disable_comment", creatorInfo.isCommentDisabled() || !Boolean.TRUE.equals(detail.getAllowComment()));
        postInfo.put("disable_duet", creatorInfo.isDuetDisabled() || !Boolean.TRUE.equals(detail.getAllowDuet()));
        postInfo.put("disable_stitch", creatorInfo.isStitchDisabled() || !Boolean.TRUE.equals(detail.getAllowStitch()));
        postInfo.put("video_cover_timestamp_ms", detail.getCoverTimestampMs() == null ? 1000 : detail.getCoverTimestampMs());
        postInfo.put("brand_content_toggle", Boolean.TRUE.equals(detail.getBrandContent()));
        postInfo.put("brand_organic_toggle", Boolean.TRUE.equals(detail.getCommercialContent()));
        postInfo.put("is_aigc", Boolean.TRUE.equals(detail.getAigcContent()));

        Map<String, Object> sourceInfo = new LinkedHashMap<>();
        sourceInfo.put("source", uploadSource.isPullFromUrl() ? "PULL_FROM_URL" : "FILE_UPLOAD");
        if (uploadSource.isPullFromUrl()) {
            sourceInfo.put("video_url", uploadSource.pullUrl);
        } else {
            sourceInfo.put("video_size", uploadSource.getVideoSize());
            sourceInfo.put("chunk_size", uploadSource.getChunkSize());
            sourceInfo.put("total_chunk_count", uploadSource.getTotalChunkCount());
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("post_info", postInfo);
        payload.put("source_info", sourceInfo);
        return payload;
    }

    private String resolvePrivacyLevel(String requestedPrivacyLevel, TkTiktokApiClient.CreatorInfo creatorInfo) {
        List<String> options = creatorInfo.getPrivacyLevelOptions();
        String requested = StrUtil.blankToDefault(requestedPrivacyLevel, "SELF_ONLY");
        if (CollUtil.isEmpty(options)) {
            return requested;
        }
        if (options.stream().anyMatch(option -> StrUtil.equalsIgnoreCase(option, requested))) {
            return requested;
        }
        Optional<String> selfOnly = options.stream()
                .filter(option -> StrUtil.equalsIgnoreCase(option, "SELF_ONLY"))
                .findFirst();
        return selfOnly.orElse(options.get(0));
    }

    private void failDetail(TkTiktokPublishDetailDO detail, String reason) {
        if ("INIT_IN_FLIGHT".equals(detail.getInitPhase()) || "RECOVERY_REQUIRED".equals(detail.getInitPhase())) {
            markInitRecovery(detail);
            return;
        }
        if (StrUtil.isNotBlank(detail.getPublishId()) && !isTikTokPublishFailed(detail.getTiktokStatus())) {
            markInitRecovery(detail);
            return;
        }
        detail.setStatus(STATUS_FAILED);
        detail.setTiktokStatus("FAILED");
        detail.setFailReason(StrUtils.maxLength(reason, 512));
        detail.setLastSyncTime(LocalDateTime.now());
        if (updateActiveDetail(detail) != 1) {
            return;
        }
        businessLogService.error(detail.getBusinessTraceId(), "TIKTOK_PUBLISH", detail.getPublishTaskId(), "DETAIL_FAILED", STATUS_FAILED,
                StrUtil.format("账号 {} 发布失败：{}", detail.getAccountDisplayName(), reason), detail);
    }

    private void refreshTaskSummary(Long taskId) {
        TkTiktokPublishTaskDO task = publishTaskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        List<TkTiktokPublishDetailDO> details = publishDetailMapper.selectListByTaskId(taskId);
        int success = (int) details.stream().filter(detail -> STATUS_SUCCESS.equals(detail.getStatus())).count();
        int failed = (int) details.stream().filter(detail -> STATUS_FAILED.equals(detail.getStatus())).count();
        int pending = details.size() - success - failed;
        task.setSuccessCount(success);
        task.setFailedCount(failed);
        task.setPendingCount(pending);
        if (failed == 0 && pending == 0) {
            task.setStatus(STATUS_SUCCESS);
        } else if (failed > 0 && pending == 0 && success > 0) {
            task.setStatus(STATUS_PARTIAL_SUCCESS);
        } else if (failed > 0 && pending == 0) {
            task.setStatus(STATUS_FAILED);
        } else if (success == 0 && failed == 0 && pending == details.size()) {
            task.setStatus(STATUS_PENDING);
        } else {
            task.setStatus(STATUS_PROCESSING);
        }
        if (task.getScheduledAt() != null && StrUtil.equalsAny(task.getStatus(),
                STATUS_SUCCESS, STATUS_FAILED, STATUS_PARTIAL_SUCCESS)) {
            task.setScheduleStatus(task.getStatus());
            task.setFinishedAt(LocalDateTime.now());
        }
        publishTaskMapper.updateById(task);
        if (StrUtil.equalsAny(task.getStatus(), STATUS_SUCCESS, STATUS_FAILED, STATUS_PARTIAL_SUCCESS)
                && StrUtil.isNotBlank(task.getScheduledLocalPath())
                && !"CLEANED".equals(task.getScheduledMediaStatus())) {
            cleanupScheduledMediaAfterCommit(task);
        }
        if (STATUS_FAILED.equals(task.getStatus()) || STATUS_PARTIAL_SUCCESS.equals(task.getStatus())) {
            businessLogService.warn(task.getBusinessTraceId(), "TIKTOK_PUBLISH", task.getId(), "SUMMARY", task.getStatus(),
                    StrUtil.format("发布任务异常：成功 {}，失败 {}，待处理 {}", success, failed, pending), task);
        } else if (STATUS_SUCCESS.equals(task.getStatus())) {
            businessLogService.info(task.getBusinessTraceId(), "TIKTOK_PUBLISH", task.getId(), "SUMMARY", task.getStatus(),
                    StrUtil.format("发布任务完成：成功 {}", success), task);
        }
    }

    private TkTiktokPublishTaskDO validateTaskReadable(Long id) {
        TkTiktokPublishTaskDO task = publishTaskMapper.selectById(id);
        if (task == null) {
            throw exception(TK_TIKTOK_PUBLISH_TASK_NOT_EXISTS);
        }
        dataScopeService.validateReadable(task.getTenantId(), task.getCompanyId(), task.getCreator());
        return task;
    }

    private TkTiktokPublishDetailDO validateDetailReadable(Long id) {
        TkTiktokPublishDetailDO detail = publishDetailMapper.selectById(id);
        if (detail == null) {
            throw exception(TK_TIKTOK_PUBLISH_DETAIL_NOT_EXISTS);
        }
        dataScopeService.validateReadable(detail.getTenantId(), detail.getCompanyId(), detail.getCreator());
        return detail;
    }

    private boolean defaultBool(Boolean requested, Boolean accountDefault, boolean fallback) {
        if (requested != null) {
            return requested;
        }
        return accountDefault == null ? fallback : accountDefault;
    }

    TkTiktokApiClient.CreatorInfo queryCreatorInfoWithRetry(Long accountId) {
        String accessToken = tokenService.getValidAccessToken(accountId);
        TkTiktokApiClient.CreatorInfo result = apiClient.queryCreatorInfo(accessToken);
        if (result.isAccessTokenInvalid()) {
            result = apiClient.queryCreatorInfo(tokenService.forceRefreshAccessToken(accountId));
        }
        return result;
    }

    private TkTiktokApiClient.PublishResult initPhotoPostWithRetry(Long accountId, Map<String, Object> payload) {
        String token = tokenService.getValidAccessToken(accountId);
        TkTiktokApiClient.PublishResult result = apiClient.initPhotoPost(token, payload);
        if (result.isAccessTokenInvalid() && acquireBudget(accountId, true)) result = apiClient.initPhotoPost(tokenService.forceRefreshAccessToken(accountId), payload);
        return result;
    }

    TkTiktokApiClient.PublishResult initVideoPostWithRetry(Long accountId, String postMode,
                                                           Map<String, Object> payload) {
        String accessToken = tokenService.getValidAccessToken(accountId);
        TkTiktokApiClient.PublishResult result = apiClient.initVideoPost(accessToken, postMode, payload);
        if (result.isAccessTokenInvalid() && acquireBudget(accountId, true)) {
            result = apiClient.initVideoPost(tokenService.forceRefreshAccessToken(accountId), postMode, payload);
        }
        return result;
    }

    TkTiktokApiClient.PostStatusResult fetchPostStatusWithRetry(Long accountId, String publishId) {
        if (!acquireBudget(accountId, false)) {
            throw new IllegalStateException("TikTok status budget deferred");
        }
        String accessToken = tokenService.getValidAccessToken(accountId);
        TkTiktokApiClient.PostStatusResult result = apiClient.fetchPostStatusOnce(accessToken, publishId);
        if (result != null && result.isAccessTokenInvalid() && acquireBudget(accountId, false)) {
            result = apiClient.fetchPostStatusOnce(tokenService.forceRefreshAccessToken(accountId), publishId);
        }
        return result;
    }

    private TkTiktokApiClient.VideoQueryResult queryVideoShareUrlWithRetry(Long accountId, List<String> videoIds) {
        String accessToken = tokenService.getValidAccessToken(accountId);
        TkTiktokApiClient.VideoQueryResult result = apiClient.queryVideoShareUrl(accessToken, videoIds);
        if (result.isAccessTokenInvalid()) {
            result = apiClient.queryVideoShareUrl(tokenService.forceRefreshAccessToken(accountId), videoIds);
        }
        return result;
    }

    @PreDestroy
    public void destroy() {
        creatorPreviewExecutor.shutdownNow();
        retryExecutorService.shutdown();
    }

    private UploadSource resolvePreparedSource(String url, String contentType, Long accountId, Long tenantId, Long companyId) {
        String prepared = filePreparationService.prepareOwned(url, tenantId, companyId);
        TkTiktokPullSourceResolver.PullDecision decision = pullSourceResolver.resolveStrict(prepared, accountId, verifiedDomain(accountId));
        if (decision == null || !decision.isEligible()) throw new IllegalStateException("发布文件直拉校验失败：" + (decision == null ? "PULL_RESOLVER_UNAVAILABLE" : decision.getReasonCode()));
        UploadSource source = UploadSource.pullFromUrl(normalizeVideoMimeType(contentType, prepared));
        source.pullUrl = decision.getPullUrl(); source.videoSize = decision.getFileSize(); return source;
    }

    private UploadSource resolveUploadSource(String outputUrl, String contentType) {
        return resolveLegacyUploadSource(outputUrl, contentType, true, apiClient.getVerifiedPullDomain());
    }

    private UploadSource resolveUploadSource(String outputUrl, String contentType, Long accountId, boolean preferPull) {
        if (preferPull && pullSourceResolver != null) {
            TkTiktokPullSourceResolver.PullDecision decision;
            try {
                decision = pullSourceResolver.resolve(outputUrl, accountId, verifiedDomain(accountId));
            } catch (RuntimeException ex) {
                decision = null; // Pre-init probe failure always retains the FILE_UPLOAD fallback.
            }
            if (decision != null && decision.isEligible()) {
                UploadSource source = UploadSource.pullFromUrl(normalizeVideoMimeType(contentType, outputUrl));
                source.pullUrl = decision.getPullUrl();
                source.videoSize = decision.getFileSize();
                return source;
            }
        }
        if (mediaUploadService != null) {
            outputUrl = mediaUploadService.refreshReadUrl(outputUrl);
        }
        return resolveLegacyUploadSource(outputUrl, contentType, false, null);
    }

    private String verifiedDomain(Long accountId) {
        return clientFor(accountMapper == null ? null : accountMapper.selectById(accountId)).getVerifiedPullDomain();
    }

    private UploadSource resolveLegacyUploadSource(String outputUrl, String contentType, boolean allowLegacyPull, String domain) {
        if (scheduledMediaService != null && StrUtil.isNotBlank(outputUrl)
                && !StrUtil.startWithIgnoreCase(outputUrl, "http://")
                && !StrUtil.startWithIgnoreCase(outputUrl, "https://")) {
            Path persistentFile = scheduledMediaService.resolve(outputUrl);
            try {
                return UploadSource.persistentFileUpload(persistentFile, Files.size(persistentFile),
                        normalizeVideoMimeType(contentType, outputUrl));
            } catch (Exception ex) {
                throw new IllegalStateException("读取定时发布素材失败：" + ex.getMessage(), ex);
            }
        }
        if (allowLegacyPull && isVerifiedPullUrl(outputUrl, domain)) {
            UploadSource source = UploadSource.pullFromUrl(normalizeVideoMimeType(contentType, outputUrl));
            source.pullUrl = outputUrl;
            return source;
        }
        if (!StrUtil.startWithIgnoreCase(outputUrl, "http://") && !StrUtil.startWithIgnoreCase(outputUrl, "https://")) {
            throw new IllegalStateException("输出视频不是公网 HTTPS，且服务端无法读取本地相对地址：" + outputUrl);
        }
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("tk-tiktok-publish-", extensionForMime(contentType, outputUrl));
            TkTiktokMediaTransfer.download(outputUrl, tempFile, TkTiktokMediaTransfer.CONTENT_POSTING_VIDEO_MAX_BYTES);
            long videoSize = Files.size(tempFile);
            return UploadSource.fileUpload(tempFile, videoSize, normalizeVideoMimeType(contentType, outputUrl));
        } catch (Exception ex) {
            if (tempFile != null) {
                deleteTempFile(tempFile);
            }
            if (ex instanceof IllegalStateException) {
                throw (IllegalStateException) ex;
            }
            throw new IllegalStateException("服务端下载输出视频失败：" + ex.getMessage(), ex);
        }
    }

    private String inferVideoMimeType(String videoUrl) {
        return normalizeVideoMimeType(null, videoUrl);
    }

    private String normalizeVideoMimeType(String contentType, String videoUrl) {
        String mimeType = StrUtil.blankToDefault(contentType, "").toLowerCase(Locale.ROOT);
        if (StrUtil.isBlank(mimeType)) {
            String lowerUrl = StrUtil.blankToDefault(videoUrl, "").toLowerCase(Locale.ROOT);
            if (lowerUrl.contains(".mov")) {
                mimeType = "video/quicktime";
            } else if (lowerUrl.contains(".webm")) {
                mimeType = "video/webm";
            } else {
                mimeType = "video/mp4";
            }
        }
        if (!StrUtil.equalsAny(mimeType, "video/mp4", "video/quicktime", "video/webm")) {
            throw new IllegalArgumentException("TikTok 不支持的视频 MIME 类型：" + contentType);
        }
        return mimeType;
    }

    private String extensionForMime(String contentType, String videoUrl) {
        String mimeType = normalizeVideoMimeType(contentType, videoUrl);
        if ("video/quicktime".equals(mimeType)) {
            return ".mov";
        }
        if ("video/webm".equals(mimeType)) {
            return ".webm";
        }
        return ".mp4";
    }

    private boolean isVerifiedPullUrl(String outputUrl, String domain) {
        String verifiedPullDomain = StrUtil.trim(domain);
        if (!StrUtil.startWithIgnoreCase(outputUrl, "https://") || StrUtil.isBlank(verifiedPullDomain)) {
            return false;
        }
        try {
            URI outputUri = URI.create(outputUrl);
            String outputHost = StrUtil.emptyToDefault(outputUri.getHost(), "").toLowerCase(Locale.ROOT);
            if (StrUtil.startWithIgnoreCase(verifiedPullDomain, "https://")) {
                URI verifiedUri = URI.create(verifiedPullDomain);
                String verifiedHost = StrUtil.emptyToDefault(verifiedUri.getHost(), "").toLowerCase(Locale.ROOT);
                String verifiedPath = StrUtil.emptyToDefault(verifiedUri.getPath(), "");
                return StrUtil.isNotBlank(verifiedHost)
                        && outputHost.equals(verifiedHost)
                        && StrUtil.startWith(outputUri.getPath(), verifiedPath);
            }
            String normalizedDomain = verifiedPullDomain.toLowerCase(Locale.ROOT);
            return outputHost.equals(normalizedDomain) || outputHost.endsWith("." + normalizedDomain);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static class UploadSource {

        private final boolean pullFromUrl;
        private final Path videoFile;
        private long videoSize;
        private String pullUrl;
        private final long chunkSize;
        private final int totalChunkCount;
        private final String mimeType;
        private final boolean temporary;

        private UploadSource(boolean pullFromUrl, Path videoFile, long videoSize, long chunkSize,
                             int totalChunkCount, String mimeType, boolean temporary) {
            this.pullFromUrl = pullFromUrl;
            this.videoFile = videoFile;
            this.videoSize = videoSize;
            this.chunkSize = chunkSize;
            this.totalChunkCount = totalChunkCount;
            this.mimeType = mimeType;
            this.temporary = temporary;
        }

        private static UploadSource pullFromUrl(String mimeType) {
            return new UploadSource(true, null, 0L, 0L, 0, mimeType, false);
        }

        private static UploadSource fileUpload(Path videoFile, long videoSize, String mimeType) {
            TkTiktokUploadPlanner.UploadPlan plan = TkTiktokUploadPlanner.plan(videoSize);
            return new UploadSource(false, videoFile, videoSize, plan.getChunkSize(),
                    plan.getTotalChunkCount(), mimeType, true);
        }

        private static UploadSource persistentFileUpload(Path videoFile, long videoSize, String mimeType) {
            if (videoSize > TkTiktokMediaTransfer.CONTENT_POSTING_VIDEO_MAX_BYTES) {
                throw new IllegalArgumentException("TikTok 发布视频不能超过 2 GB");
            }
            TkTiktokUploadPlanner.UploadPlan plan = TkTiktokUploadPlanner.plan(videoSize);
            return new UploadSource(false, videoFile, videoSize, plan.getChunkSize(),
                    plan.getTotalChunkCount(), mimeType, false);
        }

        private boolean isPullFromUrl() {
            return pullFromUrl;
        }

        private Path getVideoFile() {
            return videoFile;
        }

        private long getVideoSize() {
            return videoSize;
        }

        private long getChunkSize() {
            return chunkSize;
        }

        private int getTotalChunkCount() {
            return totalChunkCount;
        }

        private String getMimeType() {
            return mimeType;
        }

        private void cleanup() {
            if (temporary && videoFile != null) {
                deleteTempFile(videoFile);
            }
        }

    }

    private void cleanupScheduledMediaAfterCommit(TkTiktokPublishTaskDO task) {
        Runnable cleanup = () -> cleanupTerminalScheduledMedia(task);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanup.run();
                }
            });
        } else {
            cleanup.run();
        }
    }

    private void registerScheduledMediaRollbackCleanup(String storedPath) {
        if (scheduledMediaService == null || StrUtil.isBlank(storedPath)
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == TransactionSynchronization.STATUS_COMMITTED) {
                    return;
                }
                try {
                    scheduledMediaService.cleanup(storedPath);
                } catch (RuntimeException ex) {
                    log.warn("[registerScheduledMediaRollbackCleanup][path({}) cleanup failed]", storedPath, ex);
                }
            }
        });
    }

    private void cleanupTerminalScheduledMedia(TkTiktokPublishTaskDO task) {
        if (scheduledMediaService == null || StrUtil.isBlank(task.getScheduledLocalPath())) {
            return;
        }
        String mediaStatus;
        String failReason;
        try {
            scheduledMediaService.cleanup(task.getScheduledLocalPath());
            mediaStatus = "CLEANED";
            failReason = null;
        } catch (RuntimeException ex) {
            mediaStatus = "CLEANUP_FAILED";
            failReason = StrUtils.maxLength(ex.getMessage(), 512);
            log.warn("[cleanupTerminalScheduledMedia][taskId({}) cleanup failed]", task.getId(), ex);
        }
        persistScheduledMediaCleanupStatus(task.getId(), mediaStatus, failReason);
    }

    private void persistScheduledMediaCleanupStatus(Long taskId, String mediaStatus, String failReason) {
        Runnable update = () -> publishTaskMapper.updateScheduledMediaCleanup(taskId, mediaStatus, failReason);
        if (transactionManager == null) {
            update.run();
            return;
        }
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.executeWithoutResult(status -> update.run());
    }

    private static void deleteTempFile(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (Exception ex) {
            log.warn("[deleteTempFile][failed to delete temporary TikTok video {}]", file, ex);
        }
    }

}
