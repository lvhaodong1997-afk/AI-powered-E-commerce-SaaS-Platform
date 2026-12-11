package cn.iocoder.yudao.module.tk.service.open.tiktok;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.controller.open.tiktok.vo.TkOpenTiktokPublishVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkOpenTiktokPublishQueueVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.openapi.*;
import cn.iocoder.yudao.module.tk.dal.mysql.openapi.*;
import cn.iocoder.yudao.module.tk.framework.openapi.*;
import cn.iocoder.yudao.module.tk.service.open.api.TkOpenApiCallbackService;
import cn.iocoder.yudao.module.tk.service.open.platform.TkOpenPublishPlatformAdapter;
import cn.iocoder.yudao.module.tk.service.open.platform.TkOpenTiktokPlatformAdapter;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokChannelService;
import cn.iocoder.yudao.module.tk.service.open.platform.TkOpenPublishPlatformRegistry;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokApiClient;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokMediaTransfer;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokPullSourceResolver;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokPublishRequestBudget;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokStatusPollSchedule;
import cn.iocoder.yudao.module.tk.service.upload.TkLocalUploadStorageService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.annotation.PreDestroy;
import javax.annotation.PostConstruct;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.locks.ReentrantLock;
import javax.annotation.Resource;
import java.security.MessageDigest;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.util.stream.Collectors;

@Service
@Slf4j
public class TkOpenTiktokPublishService {

    private static final ZoneId BEIJING_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int INITIALIZATION_LEASE_MINUTES = 15;
    private static final int STATUS_STALE_MINUTES = 2;
    private static final int WORKER_LEASE_MINUTES = 3;

    private final TkOpenTiktokPublishTaskMapper taskMapper;
    private final TkOpenTiktokPublishDetailMapper detailMapper;
    private final TkOpenTiktokMediaMapper mediaMapper;
    private final TkOpenTiktokConnectionMapper connectionMapper;
    private final TkOpenApiIdempotencyMapper idempotencyMapper;
    private final TkOpenPublishPlatformRegistry platformRegistry;
    private final TkOpenApiCallbackService callbackService;
    private final TkOpenApiSecretCipher secretCipher;
    private final TkLocalUploadStorageService localStorageService;
    private final TkOpenTiktokMediaService mediaService;
    private final TkOpenTiktokScheduleTimeService scheduleTimeService;
    @Resource
    private TkOpenTiktokConnectionTokenService connectionTokenService;
    private static final int DEFAULT_PUBLISH_WORKER_COUNT = 2;
    private final Set<String> inFlightDetailKeys = ConcurrentHashMap.newKeySet();
    private final Set<String> inFlightRecoveryKeys = ConcurrentHashMap.newKeySet();
    private final ReentrantLock dispatchLock = new ReentrantLock();
    private ExecutorService executor = newPublishExecutor(DEFAULT_PUBLISH_WORKER_COUNT, "tk-publish-prepare-");
    private ExecutorService uploadExecutor = newPublishExecutor(DEFAULT_PUBLISH_WORKER_COUNT, "tk-publish-upload-");
    private ExecutorService recoveryExecutor = newPublishExecutor(1, "tk-publish-recovery-");
    private final ScheduledExecutorService heartbeats = Executors.newScheduledThreadPool(1);
    @Value("${tk.open-api.publish.worker-count:2}")
    private int publishWorkerCount = DEFAULT_PUBLISH_WORKER_COUNT;
    @Value("${tk.open-api.publish.upload-worker-count:2}")
    private int uploadWorkerCount = DEFAULT_PUBLISH_WORKER_COUNT;
    @Value("${tk.open-api.publish.recovery-worker-count:1}")
    private int recoveryWorkerCount = 1;
    @Value("${tk.open-api.publish.upload-url-max-retries:2}")
    private int uploadUrlMaxRetries = 2;
    @Resource private TkOpenTiktokPublishAttemptService attemptService;
    @Resource private TkOpenTiktokPublishTerminalService terminalService;
    @Resource private TkOpenTiktokPublishTaskMediaMapper taskMediaMapper;
    @Resource private TkOpenTiktokPublishResponseJournal responseJournal;
    @Resource private TkTiktokPullSourceResolver pullSourceResolver;
    @Resource private cn.iocoder.yudao.module.tk.service.upload.TkPublishFilePreparationService filePreparationService;
    private boolean dualBucketEnabled() { return filePreparationService != null && filePreparationService.isEnabled(); }
    @Resource private TkTiktokPublishRequestBudget requestBudget;
    private volatile boolean stopping;

    @PostConstruct
    void configurePublishExecutor() {
        ExecutorService previous = executor;
        executor = newPublishExecutor(publishWorkerCount, "tk-publish-prepare-");
        previous.shutdownNow();
        previous = uploadExecutor;
        uploadExecutor = newPublishExecutor(uploadWorkerCount, "tk-publish-upload-");
        previous.shutdownNow();
        previous = recoveryExecutor;
        recoveryExecutor = newPublishExecutor(recoveryWorkerCount, "tk-publish-recovery-");
        previous.shutdownNow();
    }

    private ExecutorService newPublishExecutor(int workerCount, String prefix) {
        int workers = Math.max(1, workerCount);
        AtomicInteger sequence = new AtomicInteger();
        return new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS,
                new SynchronousQueue<>(), runnable -> new Thread(runnable, prefix + sequence.incrementAndGet()),
                new ThreadPoolExecutor.AbortPolicy());
    }

    public TkOpenTiktokPublishService(TkOpenTiktokPublishTaskMapper taskMapper,
                                      TkOpenTiktokPublishDetailMapper detailMapper,
                                      TkOpenTiktokMediaMapper mediaMapper,
                                      TkOpenTiktokConnectionMapper connectionMapper,
                                      TkOpenApiIdempotencyMapper idempotencyMapper,
                                      TkOpenPublishPlatformRegistry platformRegistry,
                                      TkOpenApiCallbackService callbackService,
                                      TkOpenApiSecretCipher secretCipher,
                                      TkLocalUploadStorageService localStorageService) {
        this(taskMapper, detailMapper, mediaMapper, connectionMapper, idempotencyMapper, platformRegistry,
                callbackService, secretCipher, localStorageService, null, null);
    }

    public TkOpenTiktokPublishService(TkOpenTiktokPublishTaskMapper taskMapper,
                                      TkOpenTiktokPublishDetailMapper detailMapper,
                                      TkOpenTiktokMediaMapper mediaMapper,
                                      TkOpenTiktokConnectionMapper connectionMapper,
                                      TkOpenApiIdempotencyMapper idempotencyMapper,
                                      TkOpenPublishPlatformRegistry platformRegistry,
                                      TkOpenApiCallbackService callbackService,
                                      TkOpenApiSecretCipher secretCipher,
                                      TkLocalUploadStorageService localStorageService,
                                      TkOpenTiktokMediaService mediaService) {
        this(taskMapper, detailMapper, mediaMapper, connectionMapper, idempotencyMapper, platformRegistry,
                callbackService, secretCipher, localStorageService, mediaService, null);
    }

    @Autowired
    public TkOpenTiktokPublishService(TkOpenTiktokPublishTaskMapper taskMapper,
                                      TkOpenTiktokPublishDetailMapper detailMapper,
                                      TkOpenTiktokMediaMapper mediaMapper,
                                      TkOpenTiktokConnectionMapper connectionMapper,
                                      TkOpenApiIdempotencyMapper idempotencyMapper,
                                      TkOpenPublishPlatformRegistry platformRegistry,
                                      TkOpenApiCallbackService callbackService,
                                      TkOpenApiSecretCipher secretCipher,
                                      TkLocalUploadStorageService localStorageService,
                                      TkOpenTiktokMediaService mediaService,
                                      TkOpenTiktokScheduleTimeService scheduleTimeService) {
        this.taskMapper = taskMapper;
        this.detailMapper = detailMapper;
        this.mediaMapper = mediaMapper;
        this.connectionMapper = connectionMapper;
        this.idempotencyMapper = idempotencyMapper;
        this.platformRegistry = platformRegistry;
        this.callbackService = callbackService;
        this.secretCipher = secretCipher;
        this.localStorageService = localStorageService;
        this.mediaService = mediaService;
        this.scheduleTimeService = scheduleTimeService == null
                ? new TkOpenTiktokScheduleTimeService() : scheduleTimeService;
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokPublishVO.TaskResp create(TkOpenTiktokPublishVO.TaskCreateReq request, String idempotencyKey) {
        return createInternal(request, idempotencyKey, requestHash(request));
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokPublishVO.TaskResp createQuick(TkOpenTiktokPublishVO.QuickTaskCreateReq request,
                                                      String idempotencyKey) {
        validateIdempotencyKey(idempotencyKey);
        String clientId = currentClient();
        String hash = requestHash(request);
        TkOpenApiIdempotencyDO existing = idempotencyMapper.selectByClientAndKey(clientId, idempotencyKey);
        if (existing != null && (existing.getExpireTime() == null || existing.getExpireTime().isAfter(LocalDateTime.now()))) {
            return resolveIdempotentResult(clientId, hash, existing, false);
        }
        if (existing != null) {
            idempotencyMapper.deleteExpired(clientId, idempotencyKey, LocalDateTime.now());
        }
        TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndExternalAccountId(
                clientId, request.getExternalAccountId());
        if (connection == null) {
            throw TkOpenApiException.notFound("CONNECTION_NOT_FOUND", "connection does not exist");
        }
        if (!"AUTHORIZED".equals(connection.getAuthStatus())) {
            throw TkOpenApiException.badRequest("CONNECTION_NOT_AUTHORIZED", "connection is not authorized");
        }
        if (mediaService == null) {
            throw TkOpenApiException.unavailable("MEDIA_SERVICE_UNAVAILABLE", "remote media service is unavailable");
        }
        TkOpenTiktokMediaDO media = mediaService.createRemote(request.getVideoUrl(), request.getFileName(),
                request.getContentType(), request.getCoverTimestampMs());
        TkOpenTiktokPublishVO.TaskCreateReq taskRequest = new TkOpenTiktokPublishVO.TaskCreateReq();
        taskRequest.setConnectionIds(Collections.singletonList(connection.getConnectionId()));
        taskRequest.setMediaId(media.getMediaId());
        taskRequest.setTitle(request.getTitle());
        taskRequest.setCaption(request.getCaption());
        taskRequest.setPostMode(StrUtil.blankToDefault(request.getPostMode(), "DIRECT_POST"));
        taskRequest.setPrivacyLevel(StrUtil.blankToDefault(request.getPrivacyLevel(), "PUBLIC_TO_EVERYONE"));
        taskRequest.setAllowComment(request.getAllowComment());
        taskRequest.setAllowDuet(request.getAllowDuet());
        taskRequest.setAllowStitch(request.getAllowStitch());
        taskRequest.setCommercialContent(request.getCommercialContent());
        taskRequest.setBrandContent(request.getBrandContent());
        taskRequest.setAigcContent(request.getAigcContent());
        taskRequest.setExternalRequestId(request.getExternalRequestId());
        taskRequest.setScheduledAt(request.getScheduledAt());
        taskRequest.setRegionCode(request.getRegionCode());
        return createInternal(taskRequest, idempotencyKey, hash);
    }

    private TkOpenTiktokPublishVO.TaskResp createInternal(TkOpenTiktokPublishVO.TaskCreateReq request,
                                                           String idempotencyKey, String hash) {
        validateIdempotencyKey(idempotencyKey);
        validatePublishRequest(request);
        String clientId = TkOpenApiContext.getRequiredPrincipal().getClientId();
        LocalDateTime now = LocalDateTime.now();
        TkOpenApiIdempotencyDO existing = idempotencyMapper.selectByClientAndKey(clientId, idempotencyKey);
        if (existing != null) {
            if (existing.getExpireTime() == null || existing.getExpireTime().isAfter(now)) {
                return resolveIdempotentResult(clientId, hash, existing, false);
            }
            idempotencyMapper.deleteExpired(clientId, idempotencyKey, now);
        }
        TkOpenTiktokScheduleTimeService.ScheduleTime scheduleTime =
                scheduleTimeService.resolve(request.getScheduledAt(), request.getRegionCode());
        LocalDateTime scheduledAt = scheduleTime == null ? null : scheduleTime.scheduledDateTime();
        int requestedAccountCount = request.getConnectionIds() == null ? 0
                : new LinkedHashSet<>(request.getConnectionIds()).size();
        validateSchedule(request, scheduleTime, requestedAccountCount);
        String mediaType = normalizeMediaType(request.getMediaType());
        List<TkOpenTiktokMediaDO> photoMedia = "PHOTO".equals(mediaType)
                ? requirePhotoMedia(clientId, request.getPhotoMediaIds()) : Collections.emptyList();
        TkOpenTiktokMediaDO media = "VIDEO".equals(mediaType)
                ? mediaMapper.selectByClientAndMediaId(clientId, request.getMediaId()) : photoMedia.get(0);
        if (media == null) throw TkOpenApiException.notFound("MEDIA_NOT_FOUND", "media does not exist");
        if (!"READY".equals(media.getStatus())) throw TkOpenApiException.badRequest("MEDIA_NOT_READY", "media is not ready");
        if ("VIDEO".equals(mediaType) && "PHOTO".equalsIgnoreCase(media.getMediaType()))
            throw TkOpenApiException.badRequest("VIDEO_MEDIA_TYPE_INVALID", "video publish requires VIDEO media");
        LinkedHashSet<String> requestedIds = new LinkedHashSet<>(request.getConnectionIds());
        List<TkOpenTiktokConnectionDO> connections = connectionMapper.selectListByClientAndIds(clientId, requestedIds);
        if (connections.size() != requestedIds.size()) {
            throw TkOpenApiException.notFound("CONNECTION_NOT_FOUND", "one or more connections do not exist");
        }
        for (TkOpenTiktokConnectionDO connection : connections) {
            if (!"AUTHORIZED".equals(connection.getAuthStatus()))
                throw TkOpenApiException.badRequest("CONNECTION_NOT_AUTHORIZED", "connection is not authorized");
            if ("PHOTO".equals(mediaType)) validatePhotoScope(connection.getScopes(), request.getPostMode());
        }
        boolean scheduled = scheduledAt != null;
        long strictAccounts = pullSourceResolver != null && pullSourceResolver.isStrictEnabled()
                ? connections.stream().filter(connection -> pullSourceResolver.isStrictCandidate(
                        media.getFileUrl(), connection.getId(), platform(connection).verifiedPullDomain())).count() : 0;
        if (!dualBucketEnabled() && strictAccounts > 0 && strictAccounts != connections.size())
            throw TkOpenApiException.badRequest("PULL_ACCOUNT_POLICY_MIXED", "直拉白名单内外账号请分开创建发布任务");
        boolean strictPull = dualBucketEnabled() || strictAccounts > 0;
        if ("PHOTO".equals(mediaType) && scheduled) {
            for (TkOpenTiktokMediaDO photo : photoMedia) validatePullSchedule(photo, scheduleTime);
        } else if (strictPull && scheduled) validatePullSchedule(media, scheduleTime);
        boolean preferPull = strictPull || pullSourceResolver != null && (scheduled
                ? connections.stream().allMatch(connection -> pullSourceResolver.resolve(media.getFileUrl(),
                        connection.getId(), platform(connection).verifiedPullDomain()).isEligible())
                : connections.stream().anyMatch(connection -> pullSourceResolver.isCandidate(media.getFileUrl(),
                        connection.getId(), platform(connection).verifiedPullDomain())));
        if (scheduled && !preferPull) {
            if (mediaService == null) {
                throw TkOpenApiException.unavailable("MEDIA_SERVICE_UNAVAILABLE", "scheduled media service is unavailable");
            }
            mediaService.prepareForScheduledPublish(media);
        }
        String taskId = TkOpenApiIds.next("task");
        TkOpenApiIdempotencyDO record = TkOpenApiIdempotencyDO.builder()
                .clientId(clientId).idempotencyKey(idempotencyKey).requestHash(hash)
                .resourceType("PUBLISH_TASK").resourceId(taskId).status("PROCESSING")
                .expireTime(now.plusDays(7)).build();
        try {
            idempotencyMapper.insert(record);
        } catch (DuplicateKeyException ex) {
            TkOpenApiIdempotencyDO winner = idempotencyMapper.selectByClientAndKeyForUpdate(clientId, idempotencyKey);
            if (winner != null) return resolveIdempotentResult(clientId, hash, winner, true);
            throw TkOpenApiException.unavailable("IDEMPOTENCY_RESULT_UNAVAILABLE",
                    "idempotent result is unavailable");
        }
        TkOpenTiktokPublishTaskDO task = TkOpenTiktokPublishTaskDO.builder()
                .taskId(taskId)
                .clientId(clientId)
                .mediaType(mediaType)
                .mediaId("VIDEO".equals(mediaType) ? media.getMediaId() : null)
                .photoCoverIndex("PHOTO".equals(mediaType) ? request.getPhotoCoverIndex() : null)
                .autoAddMusic("PHOTO".equals(mediaType) ? Boolean.TRUE.equals(request.getAutoAddMusic()) : null)
                .transferPolicy("PHOTO".equals(mediaType) ? "OSS_PULL_V2_STRICT"
                        : strictPull ? "OSS_PULL_V2_STRICT" : preferPull ? "OSS_PULL_V1" : "FILE_UPLOAD")
                .externalRequestId(request.getExternalRequestId())
                .title(request.getTitle())
                .caption(request.getCaption())
                .postMode(request.getPostMode())
                .privacyLevel(request.getPrivacyLevel())
                .allowComment(defaultBool(request.getAllowComment(), true))
                .allowDuet(defaultBool(request.getAllowDuet(), false))
                .allowStitch(defaultBool(request.getAllowStitch(), false))
                .commercialContent(defaultBool(request.getCommercialContent(), false))
                .brandContent(defaultBool(request.getBrandContent(), false))
                .aigcContent(defaultBool(request.getAigcContent(), true))
                .accountCount(connections.size()).successCount(0).failedCount(0).pendingCount(connections.size())
                .status(scheduled ? "SCHEDULED" : "PENDING")
                .scheduledAt(scheduledAt)
                .scheduleRegionCode(scheduled ? scheduleTime.regionCode() : null)
                .scheduleRegionName(scheduled ? scheduleTime.regionName() : null)
                .scheduleTimezone(scheduled ? scheduleTime.timezone().getId() : null)
                .scheduleUtcTime(scheduled ? scheduleTime.utcDateTime() : null)
                .scheduleBeijingTime(scheduled ? scheduleTime.beijingDateTime() : null)
                .scheduleUtcOffset(scheduled ? scheduleTime.utcOffset() : null)
                .scheduleStatus(scheduled ? "SCHEDULED" : null)
                .scheduleVersion(0)
                .build();
        taskMapper.insert(task);
        if ("PHOTO".equals(mediaType)) {
            if (taskMediaMapper == null) throw TkOpenApiException.unavailable(
                    "PHOTO_ASSOCIATION_UNAVAILABLE", "photo association service is unavailable");
            for (int index = 0; index < photoMedia.size(); index++) {
                taskMediaMapper.insert(TkOpenTiktokPublishTaskMediaDO.builder()
                        .clientId(clientId).taskId(taskId).mediaId(photoMedia.get(index).getMediaId())
                        .sortIndex(index).build());
            }
        }
        for (TkOpenTiktokConnectionDO connection : connections) {
            detailMapper.insert(TkOpenTiktokPublishDetailDO.builder()
                    .detailId(TkOpenApiIds.next("detail"))
                    .taskId(task.getTaskId()).clientId(clientId).connectionId(connection.getConnectionId())
                    .channelId(TkTiktokChannelService.stored(connection.getChannelId()))
                    .accountName(StrUtil.blankToDefault(connection.getDisplayName(), connection.getUsername()))
                    .status(scheduled ? "SCHEDULED" : "PENDING")
                    .tiktokStatus(scheduled ? "SCHEDULED" : "LOCAL_PENDING").metricsStatus("WAITING_PUBLISH")
                    .retryCount(0).build());
        }
        record.setStatus("COMPLETED");
        idempotencyMapper.updateById(record);
        if (!scheduled) submitAfterCommit(clientId, task.getTaskId());
        return toTaskResp(task);
    }

    public TkOpenTiktokPublishVO.TaskResp getTask(String taskId) {
        return toTaskResp(requireTask(currentClient(), taskId));
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokPublishVO.TaskResp reschedule(String taskId, String scheduledAt, String idempotencyKey) {
        return reschedule(taskId, scheduledAt, null, idempotencyKey);
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokPublishVO.TaskResp reschedule(String taskId, String scheduledAt,
                                                     String regionCode, String idempotencyKey) {
        validateOptionalIdempotencyKey(idempotencyKey);
        String clientId = currentClient();
        TkOpenTiktokScheduleTimeService.ScheduleTime nextSchedule = scheduleTimeService.resolve(scheduledAt, regionCode);
        if (nextSchedule == null || !nextSchedule.instant().isAfter(Instant.now())) {
            throw TkOpenApiException.badRequest("SCHEDULE_TIME_INVALID", "scheduledAt is required");
        }
        LocalDateTime nextTime = nextSchedule.scheduledDateTime();
        TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskIdForUpdate(clientId, taskId);
        if (task == null) throw TkOpenApiException.notFound("PUBLISH_TASK_NOT_FOUND", "publish task does not exist");
        if (!"SCHEDULED".equals(task.getStatus()) || task.getScheduledAt() == null) {
            throw TkOpenApiException.badRequest("SCHEDULE_NOT_MUTABLE", "only scheduled tasks can be rescheduled before execution");
        }
        List<TkOpenTiktokPublishDetailDO> details = detailMapper.selectListByClientAndTaskIdForUpdate(clientId, taskId);
        if (details.isEmpty() || details.stream().anyMatch(detail -> !"SCHEDULED".equals(detail.getStatus()))) {
            throw TkOpenApiException.conflict("SCHEDULE_ALREADY_RUNNING", "scheduled task execution has already started");
        }
        if ("OSS_PULL_V2_STRICT".equals(task.getTransferPolicy())) {
            if (isPhoto(task)) {
                for (TkOpenTiktokMediaDO photo : loadTaskPhotoMedia(clientId, task.getTaskId())) {
                    validatePullSchedule(photo, nextSchedule);
                }
            } else {
                validatePullSchedule(mediaMapper.selectByClientAndMediaId(clientId, task.getMediaId()), nextSchedule);
            }
        }
        int version = task.getScheduleVersion() == null ? 0 : task.getScheduleVersion();
        int changed = taskMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishTaskDO.class)
                .eq(TkOpenTiktokPublishTaskDO::getId, task.getId())
                .eq(TkOpenTiktokPublishTaskDO::getStatus, "SCHEDULED")
                .set(TkOpenTiktokPublishTaskDO::getScheduledAt, nextTime)
                .set(TkOpenTiktokPublishTaskDO::getScheduleRegionCode, nextSchedule.regionCode())
                .set(TkOpenTiktokPublishTaskDO::getScheduleRegionName, nextSchedule.regionName())
                .set(TkOpenTiktokPublishTaskDO::getScheduleTimezone, nextSchedule.timezone().getId())
                .set(TkOpenTiktokPublishTaskDO::getScheduleUtcTime, nextSchedule.utcDateTime())
                .set(TkOpenTiktokPublishTaskDO::getScheduleBeijingTime, nextSchedule.beijingDateTime())
                .set(TkOpenTiktokPublishTaskDO::getScheduleUtcOffset, nextSchedule.utcOffset())
                .set(TkOpenTiktokPublishTaskDO::getScheduleStatus, "SCHEDULED")
                .set(TkOpenTiktokPublishTaskDO::getScheduleVersion, version + 1));
        if (changed != 1) throw TkOpenApiException.conflict("SCHEDULE_ALREADY_RUNNING", "scheduled task execution has already started");
        task.setScheduledAt(nextTime)
                .setScheduleRegionCode(nextSchedule.regionCode())
                .setScheduleRegionName(nextSchedule.regionName())
                .setScheduleTimezone(nextSchedule.timezone().getId())
                .setScheduleUtcTime(nextSchedule.utcDateTime())
                .setScheduleBeijingTime(nextSchedule.beijingDateTime())
                .setScheduleUtcOffset(nextSchedule.utcOffset())
                .setScheduleStatus("SCHEDULED").setScheduleVersion(version + 1);
        return toTaskResp(task);
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokPublishVO.TaskResp cancel(String taskId) {
        String clientId = currentClient();
        TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskIdForUpdate(clientId, taskId);
        if (task == null) throw TkOpenApiException.notFound("PUBLISH_TASK_NOT_FOUND", "publish task does not exist");
        if (!"SCHEDULED".equals(task.getStatus()) || task.getScheduledAt() == null) {
            throw TkOpenApiException.badRequest("SCHEDULE_NOT_MUTABLE", "only scheduled tasks can be cancelled before execution");
        }
        List<TkOpenTiktokPublishDetailDO> details = detailMapper.selectListByClientAndTaskIdForUpdate(clientId, taskId);
        if (details.isEmpty() || details.stream().anyMatch(detail -> !"SCHEDULED".equals(detail.getStatus()))) {
            throw TkOpenApiException.conflict("SCHEDULE_ALREADY_RUNNING", "scheduled task execution has already started");
        }
        LocalDateTime now = LocalDateTime.now();
        int changedDetails = detailMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishDetailDO.class)
                .eq(TkOpenTiktokPublishDetailDO::getClientId, clientId)
                .eq(TkOpenTiktokPublishDetailDO::getTaskId, taskId)
                .eq(TkOpenTiktokPublishDetailDO::getStatus, "SCHEDULED")
                .set(TkOpenTiktokPublishDetailDO::getStatus, "CANCELLED")
                .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, "CANCELLED")
                .set(TkOpenTiktokPublishDetailDO::getMetricsStatus, "UNAVAILABLE")
                .set(TkOpenTiktokPublishDetailDO::getMetricsFailReason, "publish task was cancelled before execution")
                .set(TkOpenTiktokPublishDetailDO::getLastSyncTime, now));
        if (changedDetails != details.size()) {
            throw TkOpenApiException.conflict("SCHEDULE_ALREADY_RUNNING", "scheduled task execution has already started");
        }
        int version = task.getScheduleVersion() == null ? 0 : task.getScheduleVersion();
        int changedTask = taskMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishTaskDO.class)
                .eq(TkOpenTiktokPublishTaskDO::getId, task.getId())
                .eq(TkOpenTiktokPublishTaskDO::getStatus, "SCHEDULED")
                .set(TkOpenTiktokPublishTaskDO::getStatus, "CANCELLED")
                .set(TkOpenTiktokPublishTaskDO::getScheduleStatus, "CANCELLED")
                .set(TkOpenTiktokPublishTaskDO::getScheduleVersion, version + 1)
                .set(TkOpenTiktokPublishTaskDO::getPendingCount, 0)
                .set(TkOpenTiktokPublishTaskDO::getFailReason, (String) null));
        if (changedTask != 1) throw TkOpenApiException.conflict("SCHEDULE_ALREADY_RUNNING", "scheduled task execution has already started");
        task.setStatus("CANCELLED").setScheduleStatus("CANCELLED").setScheduleVersion(version + 1).setPendingCount(0);
        for (TkOpenTiktokPublishDetailDO detail : details) {
            detail.setStatus("CANCELLED").setTiktokStatus("CANCELLED").setMetricsStatus("UNAVAILABLE")
                    .setMetricsFailReason("publish task was cancelled before execution").setLastSyncTime(now);
            if (callbackService != null) publishEvent(detail, task, "publish.cancelled");
        }
        cleanupTaskMediaAfterCommit(task);
        return toTaskResp(task);
    }

    public List<TkOpenTiktokPublishVO.DetailResp> getDetails(String taskId) {
        String clientId = currentClient();
        requireTask(clientId, taskId);
        List<TkOpenTiktokPublishDetailDO> details = detailMapper.selectListByClientAndTaskId(clientId, taskId);
        Map<String, TkOpenApiEventDO> callbacks = callbackService == null ? Collections.emptyMap()
                : callbackService.currentPublishCallbacks(details);
        return details.stream().map(detail -> {
            TkOpenTiktokPublishVO.DetailResp response = toDetailResp(detail);
            TkOpenTiktokPublishAttemptDO attempt = attemptService == null ? null : attemptService.current(detail);
            if (attempt != null) {
                response.setPhase(attempt.getPhase()); response.setUploadSource(attempt.getUploadSource());
                response.setLastError(attempt.getLastError()); response.setNextReconcileTime(attempt.getNextReconcileTime());
            }
            TkOpenApiEventDO event = callbacks.get(detail.getClientId() + "|" + detail.getDetailId());
            if (event != null) { response.setCallbackStatus(event.getStatus()); response.setCallbackHttpStatus(event.getLastHttpStatus()); }
            return response;
        }).collect(Collectors.toList());
    }

    public TkOpenTiktokPublishVO.MetricsResp getMetrics(String taskId) {
        String clientId = currentClient();
        TkOpenTiktokPublishTaskDO metricsTask = requireTask(clientId, taskId);
        List<TkOpenTiktokPublishDetailDO> details = detailMapper.selectListByClientAndTaskId(clientId, taskId);
        if (details.isEmpty()) {
            throw TkOpenApiException.notFound("PUBLISH_DETAIL_NOT_FOUND", "publish detail does not exist");
        }
        if (details.size() > 1) {
            throw TkOpenApiException.badRequest("PUBLISH_METRICS_MULTI_DETAIL_UNSUPPORTED",
                    "metrics query supports one published TikTok account per task");
        }
        TkOpenTiktokPublishDetailDO detail = details.get(0);
        if (isPhoto(metricsTask)) return toMetricsResp(detail, "UNAVAILABLE", "Photo posts use platform publish status; video metrics are unavailable");
        if (StrUtil.isBlank(detail.getPublicPostId()) && StrUtil.isNotBlank(detail.getPublishId())) {
            syncDetail(detail, false);
            detail = detailMapper.selectByClientAndDetailId(clientId, detail.getDetailId());
        }
        if (detail == null) {
            throw TkOpenApiException.notFound("PUBLISH_DETAIL_NOT_FOUND", "publish detail does not exist");
        }
        TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(
                clientId, detail.getConnectionId());
        if (connection == null) {
            return toMetricsResp(detail, "FAILED", "TikTok connection does not exist");
        }
        if (!"AUTHORIZED".equals(connection.getAuthStatus())) {
            return toMetricsResp(detail, "REAUTH_REQUIRED",
                    StrUtil.blankToDefault(connection.getFailReason(), "TikTok authorization is required"));
        }
        if (StrUtil.isBlank(detail.getPublicPostId())) {
            return toMetricsResp(detail, metricsStateBeforePublicPost(detail), detail.getMetricsFailReason());
        }

        try {
            TkOpenPublishPlatformAdapter adapter = platform(connection);
            String token = validAccessToken(connection, adapter, false);
            TkOpenPublishPlatformAdapter.VideoMetricsResult result = adapter.queryVideoMetrics(
                    token, detail.getPublicPostId());
            if (result.isAccessTokenInvalid()) {
                token = validAccessToken(connection, adapter, true);
                result = adapter.queryVideoMetrics(token, detail.getPublicPostId());
            }
            if (result.isAccessTokenInvalid()) {
                return persistMetricsFailure(detail, "REAUTH_REQUIRED", "TikTok access token is invalid");
            }
            if (!result.isSuccess()) {
                return persistMetricsFailure(detail, "UNAVAILABLE",
                        StrUtil.blankToDefault(result.getFailReason(), "TikTok video metrics are unavailable"));
            }
            return persistMetrics(detail, result);
        } catch (Exception ex) {
            String reason = StrUtil.maxLength(StrUtil.blankToDefault(ex.getMessage(), "TikTok video metrics query failed"), 1000);
            String status = "AUTHORIZED".equals(connection.getAuthStatus()) ? "FAILED" : "REAUTH_REQUIRED";
            return persistMetricsFailure(detail, status, reason);
        }
    }

    public TkOpenTiktokPublishVO.MetricsBatchResp getMetricsBatch(List<String> taskIds) {
        if (taskIds == null || taskIds.isEmpty() || taskIds.size() > 50) {
            throw TkOpenApiException.badRequest("PUBLISH_METRICS_BATCH_INVALID",
                    "taskIds must contain between 1 and 50 items");
        }
        String clientId = currentClient();
        LinkedHashSet<String> requestedTaskIds = taskIds.stream()
                .filter(StrUtil::isNotBlank).collect(Collectors.toCollection(LinkedHashSet::new));
        if (requestedTaskIds.isEmpty()) {
            throw TkOpenApiException.badRequest("PUBLISH_METRICS_BATCH_INVALID",
                    "taskIds must contain at least one non-blank item");
        }

        Map<String, List<TkOpenTiktokPublishDetailDO>> detailsByTask = new LinkedHashMap<>();
        Map<String, List<TkOpenTiktokPublishVO.MetricsResp>> immediateByTask = new LinkedHashMap<>();
        Map<String, TkOpenTiktokPublishVO.MetricsResp> responseByDetail = new HashMap<>();
        Map<String, List<TkOpenTiktokPublishDetailDO>> detailsByConnection = new LinkedHashMap<>();

        for (String taskId : requestedTaskIds) {
            TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskId(clientId, taskId);
            if (task == null) {
                immediateByTask.put(taskId, Collections.singletonList(batchFailure(taskId, "NOT_FOUND",
                        "publish task does not exist")));
                continue;
            }
            List<TkOpenTiktokPublishDetailDO> details = detailMapper.selectListByClientAndTaskId(clientId, taskId);
            if (details.isEmpty()) {
                immediateByTask.put(taskId, Collections.singletonList(batchFailure(taskId, "NOT_FOUND",
                        "publish detail does not exist")));
                continue;
            }
            List<TkOpenTiktokPublishDetailDO> resolvedDetails = new ArrayList<>();
            for (TkOpenTiktokPublishDetailDO detail : details) {
                if (StrUtil.isBlank(detail.getPublicPostId()) && StrUtil.isNotBlank(detail.getPublishId())) {
                    syncDetail(detail, false);
                    detail = detailMapper.selectByClientAndDetailId(clientId, detail.getDetailId());
                }
                if (detail == null) {
                    continue;
                }
                resolvedDetails.add(detail);
                if (isPhoto(task)) {
                    responseByDetail.put(detail.getDetailId(), toMetricsResp(detail, "UNAVAILABLE", "Photo video metrics are unavailable"));
                    continue;
                }
                if (StrUtil.isBlank(detail.getPublicPostId())) {
                    responseByDetail.put(detail.getDetailId(),
                            toMetricsResp(detail, metricsStateBeforePublicPost(detail), detail.getMetricsFailReason()));
                } else {
                    detailsByConnection.computeIfAbsent(detail.getConnectionId(), key -> new ArrayList<>()).add(detail);
                }
            }
            detailsByTask.put(taskId, resolvedDetails);
        }

        for (Map.Entry<String, List<TkOpenTiktokPublishDetailDO>> entry : detailsByConnection.entrySet()) {
            String connectionId = entry.getKey();
            List<TkOpenTiktokPublishDetailDO> details = entry.getValue();
            TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(clientId, connectionId);
            if (connection == null) {
                for (TkOpenTiktokPublishDetailDO detail : details) {
                    responseByDetail.put(detail.getDetailId(), toMetricsResp(detail, "FAILED",
                            "TikTok connection does not exist"));
                }
                continue;
            }
            if (!"AUTHORIZED".equals(connection.getAuthStatus())) {
                for (TkOpenTiktokPublishDetailDO detail : details) {
                    responseByDetail.put(detail.getDetailId(), toMetricsResp(detail, "REAUTH_REQUIRED",
                            StrUtil.blankToDefault(connection.getFailReason(), "TikTok authorization is required")));
                }
                continue;
            }
            try {
                TkOpenPublishPlatformAdapter adapter = platform(connection);
                String token = validAccessToken(connection, adapter, false);
                for (int offset = 0; offset < details.size(); offset += 20) {
                    List<TkOpenTiktokPublishDetailDO> chunk = details.subList(offset,
                            Math.min(offset + 20, details.size()));
                    List<String> publicPostIds = chunk.stream().map(TkOpenTiktokPublishDetailDO::getPublicPostId)
                            .collect(Collectors.toList());
                    Map<String, TkOpenPublishPlatformAdapter.VideoMetricsResult> metrics =
                            adapter.queryVideoMetrics(token, publicPostIds);
                    if (containsInvalidAccessToken(metrics)) {
                        token = validAccessToken(connection, adapter, true);
                        metrics = adapter.queryVideoMetrics(token, publicPostIds);
                    }
                    for (TkOpenTiktokPublishDetailDO detail : chunk) {
                        TkOpenPublishPlatformAdapter.VideoMetricsResult result = metrics.get(detail.getPublicPostId());
                        if (result == null) {
                            responseByDetail.put(detail.getDetailId(), persistMetricsFailure(detail, "UNAVAILABLE",
                                    "TikTok video metrics are unavailable"));
                        } else if (result.isAccessTokenInvalid()) {
                            responseByDetail.put(detail.getDetailId(), persistMetricsFailure(detail,
                                    "REAUTH_REQUIRED", "TikTok access token is invalid"));
                        } else if (!result.isSuccess()) {
                            responseByDetail.put(detail.getDetailId(), persistMetricsFailure(detail, "UNAVAILABLE",
                                    StrUtil.blankToDefault(result.getFailReason(), "TikTok video metrics are unavailable")));
                        } else {
                            responseByDetail.put(detail.getDetailId(), persistMetrics(detail, result));
                        }
                    }
                }
            } catch (Exception ex) {
                String reason = StrUtil.maxLength(StrUtil.blankToDefault(ex.getMessage(),
                        "TikTok video metrics query failed"), 1000);
                String status = "AUTHORIZED".equals(connection.getAuthStatus()) ? "FAILED" : "REAUTH_REQUIRED";
                for (TkOpenTiktokPublishDetailDO detail : details) {
                    responseByDetail.put(detail.getDetailId(), persistMetricsFailure(detail, status, reason));
                }
            }
        }

        List<TkOpenTiktokPublishVO.MetricsResp> items = new ArrayList<>();
        for (String taskId : requestedTaskIds) {
            List<TkOpenTiktokPublishVO.MetricsResp> immediate = immediateByTask.get(taskId);
            if (immediate != null) {
                items.addAll(immediate);
                continue;
            }
            for (TkOpenTiktokPublishDetailDO detail : detailsByTask.getOrDefault(taskId, Collections.emptyList())) {
                TkOpenTiktokPublishVO.MetricsResp response = responseByDetail.get(detail.getDetailId());
                if (response != null) {
                    items.add(response);
                }
            }
        }
        TkOpenTiktokPublishVO.MetricsBatchResp response = new TkOpenTiktokPublishVO.MetricsBatchResp();
        response.setRequestedCount(requestedTaskIds.size());
        response.setResultCount(items.size());
        response.setItems(items);
        return response;
    }

    @Transactional(rollbackFor = Exception.class)
    public void retry(String detailId) {
        retryForClient(currentClient(), detailId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void retryForClient(String clientId, String detailId) {
        TkOpenTiktokPublishDetailDO detail = detailMapper.selectByClientAndDetailId(clientId, detailId);
        if (detail == null) throw TkOpenApiException.notFound("PUBLISH_DETAIL_NOT_FOUND", "publish detail does not exist");
        if (!"FAILED".equals(detail.getStatus()))
            throw TkOpenApiException.badRequest("PUBLISH_RETRY_STATUS_INVALID", "publish detail cannot be retried");
        if (StrUtil.isNotBlank(detail.getPublishId())) {
            throw TkOpenApiException.conflict("PUBLISH_RETRY_PUBLISH_ID_EXISTS",
                    "publish detail already has a TikTok publish ID and cannot be reinitialized");
        }
        taskMapper.selectByClientAndTaskIdForUpdate(clientId, detail.getTaskId());
        int changed = detailMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishDetailDO.class)
                .eq(TkOpenTiktokPublishDetailDO::getId, detail.getId())
                .eq(TkOpenTiktokPublishDetailDO::getStatus, "FAILED")
                .apply("COALESCE(retry_count,0) = {0}", defaultInt(detail.getRetryCount()))
                .set(TkOpenTiktokPublishDetailDO::getStatus, "PENDING")
                .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, "RETRY_PENDING")
                .set(TkOpenTiktokPublishDetailDO::getPublishId, null)
                .set(TkOpenTiktokPublishDetailDO::getPublicPostId, null)
                .set(TkOpenTiktokPublishDetailDO::getPublishUrl, null)
                .set(TkOpenTiktokPublishDetailDO::getMetricsStatus, "WAITING_PUBLISH")
                .set(TkOpenTiktokPublishDetailDO::getViewCount, null)
                .set(TkOpenTiktokPublishDetailDO::getLikeCount, null)
                .set(TkOpenTiktokPublishDetailDO::getCommentCount, null)
                .set(TkOpenTiktokPublishDetailDO::getShareCount, null)
                .set(TkOpenTiktokPublishDetailDO::getFailReason, null)
                .set(TkOpenTiktokPublishDetailDO::getRetryCount, defaultInt(detail.getRetryCount()) + 1));
        if (changed != 1) throw TkOpenApiException.conflict("PUBLISH_RETRY_STATUS_INVALID", "publish execution changed");
        refreshSummary(clientId, detail.getTaskId());
        submitAfterCommit(clientId, detail.getTaskId());
    }

    public TkOpenTiktokPublishQueueVO.Summary queueSummary(LocalDate date, int attentionLimit) {
        LocalDate target = date == null ? LocalDate.now(BEIJING_ZONE) : date;
        LocalDateTime refreshed = LocalDateTime.now(BEIJING_ZONE);
        LocalDateTime start = target.atStartOfDay();
        LocalDateTime end = target.plusDays(1).atStartOfDay();
        Map<String, Object> stats = detailMapper.selectQueueSummary(start, end, refreshed,
                refreshed.minusMinutes(WORKER_LEASE_MINUTES), refreshed.minusMinutes(1));
        List<TkOpenTiktokPublishQueueVO.Detail> details = queueDetails(target, null,
                Math.max(1, Math.min(attentionLimit * 4, 200)));
        TkOpenTiktokPublishQueueVO.Summary summary = new TkOpenTiktokPublishQueueVO.Summary();
        summary.setDate(target);
        summary.setRefreshedAt(refreshed);
        summary.setAttention(details.stream().filter(TkOpenTiktokPublishQueueVO.Detail::isStale)
                .limit(Math.max(1, Math.min(attentionLimit, 50))).collect(Collectors.toList()));
        summary.setPendingCount(summaryNumber(stats, "pending_count"));
        summary.setRunningCount(summaryNumber(stats, "running_count"));
        summary.setUploadingCount(summaryNumber(stats, "uploading_count"));
        summary.setRecoveryCount(summaryNumber(stats, "recovery_count"));
        summary.setStaleCount(summaryNumber(stats, "stale_count"));
        summary.setScheduledCount(summaryNumber(stats, "scheduled_count"));
        long oldestPending = summaryNumber(stats, "oldest_pending_seconds");
        summary.setOldestPendingSeconds(oldestPending <= 0 ? null : oldestPending);
        return summary;
    }

    private long summaryNumber(Map<String, Object> stats, String key) {
        Object value = stats == null ? null : stats.get(key);
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    public List<TkOpenTiktokPublishQueueVO.Detail> queueDetails(LocalDate date, String status, int limit) {
        LocalDate target = date == null ? LocalDate.now(BEIJING_ZONE) : date;
        LocalDateTime start = target.atStartOfDay();
        LocalDateTime end = target.plusDays(1).atStartOfDay();
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        LambdaQueryWrapperX<TkOpenTiktokPublishDetailDO> query = new LambdaQueryWrapperX<>();
        query.ge(TkOpenTiktokPublishDetailDO::getCreateTime, start)
                .lt(TkOpenTiktokPublishDetailDO::getCreateTime, end)
                .orderByAsc(TkOpenTiktokPublishDetailDO::getUpdateTime);
        if (StrUtil.isBlank(status)) {
            query.in(TkOpenTiktokPublishDetailDO::getStatus,
                    Arrays.asList("SCHEDULED", "PENDING", "PROCESSING", "FAILED"));
        } else {
            query.eq(TkOpenTiktokPublishDetailDO::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        query.last("LIMIT " + boundedLimit);
        List<TkOpenTiktokPublishDetailDO> rows = detailMapper.selectList(query);
        Map<String, TkOpenTiktokPublishTaskDO> tasks = new HashMap<>();
        List<String> taskIds = rows.stream().map(TkOpenTiktokPublishDetailDO::getTaskId).filter(Objects::nonNull)
                .distinct().collect(Collectors.toList());
        if (!taskIds.isEmpty()) {
            for (TkOpenTiktokPublishTaskDO task : taskMapper.selectList(new LambdaQueryWrapperX<TkOpenTiktokPublishTaskDO>()
                    .in(TkOpenTiktokPublishTaskDO::getTaskId, taskIds))) {
                tasks.put(task.getTaskId(), task);
            }
        }
        LocalDateTime now = LocalDateTime.now(BEIJING_ZONE);
        Map<String, TkOpenApiEventDO> callbacks = callbackService == null ? Collections.emptyMap()
                : callbackService.currentPublishCallbacks(rows);
        List<TkOpenTiktokPublishQueueVO.Detail> result = new ArrayList<>();
        for (TkOpenTiktokPublishDetailDO row : rows) {
            TkOpenTiktokPublishAttemptDO attempt = null;
            try { attempt = attemptService.current(row); }
            catch (Exception ex) {
                log.warn("[queueDetails][detailId({}) attempt state unavailable; stale flag may be incomplete]",
                        row.getDetailId(), ex);
            }
            LocalDateTime heartbeat = attempt == null ? null : attempt.getHeartbeatTime();
            LocalDateTime reference = heartbeat != null ? heartbeat
                    : row.getLastSyncTime() != null ? row.getLastSyncTime() : row.getUpdateTime();
            boolean stale = "PROCESSING".equals(row.getStatus())
                    ? reference != null && reference.isBefore(now.minusMinutes(WORKER_LEASE_MINUTES))
                    : "PENDING".equals(row.getStatus()) && reference != null
                        && reference.isBefore(now.minusMinutes(1));
            TkOpenTiktokPublishQueueVO.Detail item = new TkOpenTiktokPublishQueueVO.Detail();
            item.setId(row.getId()); item.setClientId(row.getClientId()); item.setTaskId(row.getTaskId());
            item.setDetailId(row.getDetailId()); item.setAccountName(row.getAccountName());
            TkOpenTiktokPublishTaskDO task = tasks.get(row.getTaskId());
            item.setTaskTitle(task == null ? null : task.getTitle());
            item.setTaskStatus(task == null ? null : task.getStatus());
            item.setStatus(row.getStatus()); item.setTiktokStatus(row.getTiktokStatus());
            item.setPhase(attempt == null ? row.getTiktokStatus() : attempt.getPhase());
            item.setTransferPolicy(task == null ? null : task.getTransferPolicy());
            item.setUploadSource(attempt == null ? null : attempt.getUploadSource());
            item.setNextReconcileTime(attempt == null ? null : attempt.getNextReconcileTime());
            TkOpenApiEventDO event = callbacks.get(row.getClientId() + "|" + row.getDetailId());
            if (event != null) { item.setCallbackStatus(event.getStatus()); item.setCallbackHttpStatus(event.getLastHttpStatus()); }
            item.setPublishId(row.getPublishId()); item.setFailReason(row.getFailReason());
            item.setLastError(attempt == null ? null : attempt.getLastError());
            item.setRetryCount(row.getRetryCount()); item.setHeartbeatTime(heartbeat);
            item.setLastSyncTime(row.getLastSyncTime()); item.setUpdateTime(row.getUpdateTime());
            LocalDateTime ageBase = row.getCreateTime() == null ? row.getUpdateTime() : row.getCreateTime();
            item.setAgeSeconds(ageBase == null ? 0 : Math.max(0, java.time.Duration.between(ageBase, now).getSeconds()));
            item.setStale(stale);
            item.setCanCancel(StrUtil.isBlank(row.getPublishId()) && ("PENDING".equals(row.getStatus())
                    || "SCHEDULED".equals(row.getStatus()))
                    && ("PENDING".equals(item.getTaskStatus()) || "SCHEDULED".equals(item.getTaskStatus())));
            // RECOVERY_REQUIRED means TikTok may already have accepted the post. It must be
            // reconciled through status sync and can never be republished from this console.
            item.setCanRetry("FAILED".equals(row.getStatus()) && StrUtil.isBlank(row.getPublishId()));
            result.add(item);
        }
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean cancelQueued(String clientId, String taskId) {
        TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskIdForUpdate(clientId, taskId);
        if (task == null) throw TkOpenApiException.notFound("PUBLISH_TASK_NOT_FOUND", "publish task does not exist");
        List<TkOpenTiktokPublishDetailDO> details = detailMapper.selectListByClientAndTaskIdForUpdate(clientId, taskId);
        if (details.isEmpty() || details.stream().anyMatch(detail -> StrUtil.isNotBlank(detail.getPublishId())
                || !("SCHEDULED".equals(detail.getStatus()) || "PENDING".equals(detail.getStatus())))) {
            throw TkOpenApiException.conflict("PUBLISH_ALREADY_RUNNING", "任务已经发起远程执行，不能人工终止");
        }
        LocalDateTime now = LocalDateTime.now(BEIJING_ZONE);
        int changed = detailMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishDetailDO.class)
                .eq(TkOpenTiktokPublishDetailDO::getClientId, clientId)
                .eq(TkOpenTiktokPublishDetailDO::getTaskId, taskId)
                .in(TkOpenTiktokPublishDetailDO::getStatus, Arrays.asList("SCHEDULED", "PENDING"))
                .set(TkOpenTiktokPublishDetailDO::getStatus, "CANCELLED")
                .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, "CANCELLED")
                .set(TkOpenTiktokPublishDetailDO::getMetricsStatus, "UNAVAILABLE")
                .set(TkOpenTiktokPublishDetailDO::getMetricsFailReason, "publish task was cancelled by operator")
                .set(TkOpenTiktokPublishDetailDO::getLastSyncTime, now));
        if (changed != details.size()) throw TkOpenApiException.conflict("PUBLISH_ALREADY_RUNNING", "任务状态已变化");
        int taskChanged = taskMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishTaskDO.class)
                .eq(TkOpenTiktokPublishTaskDO::getId, task.getId())
                .in(TkOpenTiktokPublishTaskDO::getStatus, Arrays.asList("SCHEDULED", "PENDING"))
                .set(TkOpenTiktokPublishTaskDO::getStatus, "CANCELLED")
                .set(TkOpenTiktokPublishTaskDO::getScheduleStatus, "CANCELLED")
                .set(TkOpenTiktokPublishTaskDO::getPendingCount, 0)
                .set(TkOpenTiktokPublishTaskDO::getFailReason, "publish task was cancelled by operator"));
        if (taskChanged != 1) throw TkOpenApiException.conflict("PUBLISH_ALREADY_RUNNING", "任务状态已变化");
        task.setStatus("CANCELLED").setScheduleStatus("CANCELLED").setPendingCount(0);
        for (TkOpenTiktokPublishDetailDO detail : details) {
            detail.setStatus("CANCELLED").setTiktokStatus("CANCELLED").setLastSyncTime(now);
            publishEvent(detail, task, "publish.cancelled");
        }
        cleanupTaskMediaAfterCommit(task);
        return true;
    }

    public int syncStale(int limit) {
        int count = 0;
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime initializationDeadline = now.minusMinutes(INITIALIZATION_LEASE_MINUTES);
        for (TkOpenTiktokPublishDetailDO detail
                : detailMapper.selectStaleInitializing(initializationDeadline, boundedLimit)) {
            if (recoverInterruptedInitialization(detail, initializationDeadline)) {
                count++;
            }
        }
        int remaining = boundedLimit - count;
        if (remaining <= 0) {
            return count;
        }
        for (TkOpenTiktokPublishDetailDO detail
                : detailMapper.selectDueProcessing(now, remaining)) {
            LocalDateTime nextPoll = TkTiktokStatusPollSchedule.nextPollTime(
                    now, detail.getLastSyncTime(), detail.getNextPollTime(), detail.getId());
            if (detailMapper.reserveStatusPoll(detail.getId(), now, nextPoll) == 1) {
                syncDetail(detail);
                count++;
            }
        }
        return count;
    }

    public int reconcileTerminalCallbacks(int limit) {
        int count = 0;
        for (TkOpenTiktokPublishDetailDO detail : detailMapper.selectTerminalForCallback(Math.max(1, Math.min(limit, 200)))) {
            try {
                if (terminalService.repairCallback(detail)) count++;
            } catch (Exception ex) {
                log.warn("[reconcileTerminalCallbacks][detailId({}) will retry]", detail.getDetailId(), ex);
            }
        }
        return count;
    }

    public int reconcileRecoveryRequired(int limit) {
        int count = 0;
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        for (TkOpenTiktokPublishDetailDO detail : detailMapper.selectRecoveryRequired(
                LocalDateTime.now().minusMinutes(WORKER_LEASE_MINUTES), boundedLimit)) {
            if (reconcileRecoveryDetail(detail)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Watchdog for workers whose lease expired without a durable state update.
     * Recovery is fenced transactionally and never submits a second init request.
     */
    public int recoverExpiredLeases(int limit) {
        int count = 0;
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(WORKER_LEASE_MINUTES);
        for (TkOpenTiktokPublishDetailDO detail : detailMapper.selectExpiredLeases(deadline, boundedLimit)) {
            try {
                if (attemptService.recoverExpired(detail, deadline,
                        "Worker lease expired; moved to durable recovery")) count++;
            } catch (Exception ex) {
                log.warn("[recoverExpiredLeases][detailId({}) deferred]", detail.getDetailId(), ex);
            }
        }
        return count;
    }

    public int resumeStalePending(int limit) {
        if (!dispatchLock.tryLock()) return 0;
        try {
            int boundedLimit = Math.max(1, Math.min(limit, 200));
            LocalDateTime now = LocalDateTime.now();
            List<TkOpenTiktokPublishDetailDO> pending = detailMapper.selectStalePending(now, boundedLimit);
            List<TkOpenTiktokPublishDetailDO> selected = TkOpenTiktokPublishDispatchPolicy.select(pending, now,
                    boundedLimit);
            int admitted = 0;
            for (TkOpenTiktokPublishDetailDO detail : selected) {
                if (submitDetail(detail)) admitted++;
            }
            return admitted;
        } finally {
            dispatchLock.unlock();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int dispatchDueScheduled(int limit) {
        LocalDateTime beijingNow = LocalDateTime.now(BEIJING_ZONE);
        // New records are driven by the explicit Beijing instant. Legacy rows only have
        // scheduled_at, which was written in the server's historical local timezone.
        LocalDateTime legacyNow = LocalDateTime.now();
        List<TkOpenTiktokPublishTaskDO> due = taskMapper.selectDueScheduled(beijingNow, legacyNow,
                Math.max(1, Math.min(limit, 200)));
        List<String> submitted = new ArrayList<>();
        for (TkOpenTiktokPublishTaskDO candidate : due) {
            TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskIdForUpdate(
                    candidate.getClientId(), candidate.getTaskId());
            boolean taskDue = task != null && (task.getScheduleBeijingTime() != null
                    ? !task.getScheduleBeijingTime().isAfter(beijingNow)
                    : task.getScheduledAt() != null && !task.getScheduledAt().isAfter(legacyNow));
            if (task == null || !"SCHEDULED".equals(task.getStatus()) || !taskDue) continue;
            List<TkOpenTiktokPublishDetailDO> details = detailMapper.selectListByClientAndTaskIdForUpdate(
                    task.getClientId(), task.getTaskId());
            if (details.isEmpty() || details.stream().anyMatch(detail -> !"SCHEDULED".equals(detail.getStatus()))) continue;
            int changedDetails = detailMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishDetailDO.class)
                    .eq(TkOpenTiktokPublishDetailDO::getClientId, task.getClientId())
                    .eq(TkOpenTiktokPublishDetailDO::getTaskId, task.getTaskId())
                    .eq(TkOpenTiktokPublishDetailDO::getStatus, "SCHEDULED")
                    .set(TkOpenTiktokPublishDetailDO::getStatus, "PENDING")
                    .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, "LOCAL_PENDING")
                    .set(TkOpenTiktokPublishDetailDO::getFailReason, null));
            if (changedDetails != details.size()) continue;
            int version = task.getScheduleVersion() == null ? 0 : task.getScheduleVersion();
            int changedTask = taskMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishTaskDO.class)
                    .eq(TkOpenTiktokPublishTaskDO::getId, task.getId())
                    .eq(TkOpenTiktokPublishTaskDO::getStatus, "SCHEDULED")
                    .set(TkOpenTiktokPublishTaskDO::getStatus, "PENDING")
                    .set(TkOpenTiktokPublishTaskDO::getScheduleStatus, "RUNNING")
                    .set(TkOpenTiktokPublishTaskDO::getScheduleVersion, version + 1));
            if (changedTask != 1) {
                throw new IllegalStateException("scheduled task changed during activation");
            }
            submitted.add(task.getClientId() + "\n" + task.getTaskId());
        }
        Runnable submit = () -> resumeStalePending(100);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { submit.run(); }
            });
        } else submit.run();
        return submitted.size();
    }

    void processTask(String clientId, String taskId) {
        try {
            for (TkOpenTiktokPublishDetailDO detail : detailMapper.selectListByClientAndTaskId(clientId, taskId)) {
                if (!stopping && "PENDING".equals(detail.getStatus())) processDetail(detail);
            }
        } catch (Exception ex) {
            log.error("[processTask][taskId({}) worker failed; durable recovery will resume]", taskId, ex);
        }
    }

    private void processDetail(TkOpenTiktokPublishDetailDO detail) {
        TkOpenTiktokPublishAttemptDO attempt = null;
        UploadSource source = null;
        ScheduledFuture<?> heartbeat = null;
        boolean handedOff = false;
        try {
            attempt = attemptService.claim(detail);
            if (attempt == null) return;
            detail.setStatus("PROCESSING");
            heartbeat = startHeartbeat(attempt);
            TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskId(detail.getClientId(), detail.getTaskId());
            TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(detail.getClientId(), detail.getConnectionId());
            List<TkOpenTiktokMediaDO> photos = task != null && isPhoto(task)
                    ? loadTaskPhotoMedia(detail.getClientId(), task.getTaskId()) : Collections.emptyList();
            TkOpenTiktokMediaDO media = task == null ? null : isPhoto(task)
                    ? (photos.isEmpty() ? null : photos.get(0))
                    : mediaMapper.selectByClientAndMediaId(detail.getClientId(), task.getMediaId());
            if (task == null || connection == null || media == null) throw new IllegalStateException("publish resource no longer exists");
            if (isPhoto(task)) validatePhotoScope(connection.getScopes(), task.getPostMode());
            TkOpenPublishPlatformAdapter adapter = platform(connection, detail);
            String token = validAccessToken(connection, adapter, false);
            TkOpenPublishPlatformAdapter.CreatorCapabilities creator;
            if ("UPLOAD_TO_INBOX".equals(task.getPostMode())) {
                creator = new TkOpenPublishPlatformAdapter.CreatorCapabilities(true, null,
                        Collections.emptyList(), false, false, false, null);
            } else {
                creator = adapter.queryCreatorInfo(token);
                if (creator.isAccessTokenInvalid()) {
                    token = validAccessToken(connection, adapter, true);
                    creator = adapter.queryCreatorInfo(token);
                }
                if (!creator.isSuccess()) throw new IllegalStateException(creator.getFailReason());
            }
            if (dualBucketEnabled()) {
                detail.setTiktokStatus("PREPARING_MEDIA");
                detailMapper.update(null, processingUpdate(detail).isNull(TkOpenTiktokPublishDetailDO::getPublishId)
                        .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, "PREPARING_MEDIA"));
            }
            Map<String, Object> payload;
            if (isPhoto(task)) {
                List<String> photoUrls = new ArrayList<>();
                long totalSize = 0L;
                for (TkOpenTiktokMediaDO photo : photos) {
                    UploadSource item = dualBucketEnabled()
                            ? resolvePreparedSource(photo, detail.getClientId(), adapter.verifiedPullDomain(), connection.getId())
                            : resolveStrictSource(photo, adapter.verifiedPullDomain(), connection.getId());
                    if (!item.pullFromUrl) throw new IllegalStateException("photo publish requires PULL_FROM_URL");
                    photoUrls.add(item.pullUrl);
                    totalSize += item.size;
                }
                source = UploadSource.pull(photoUrls.get(0), totalSize);
                payload = buildPhotoPayload(task, creator, photoUrls);
            } else {
                source = dualBucketEnabled()
                        ? resolvePreparedSource(media, detail.getClientId(), adapter.verifiedPullDomain(), connection.getId())
                        : "OSS_PULL_V2_STRICT".equals(task.getTransferPolicy())
                        ? resolveStrictSource(media, adapter.verifiedPullDomain(), connection.getId())
                        : "LEGACY".equals(task.getTransferPolicy()) || StrUtil.isBlank(task.getTransferPolicy())
                        ? resolveSource(media, adapter.verifiedPullDomain())
                        : resolveSource(media, adapter.verifiedPullDomain(), connection.getId(),
                                "OSS_PULL_V1".equals(task.getTransferPolicy()));
                payload = buildPayload(task, media, creator, source);
            }
            attemptService.ready(attempt, source.pullFromUrl ? "PULL_FROM_URL" : "FILE_UPLOAD",
                    source.size, source.pullFromUrl ? null : fileSha256(source.file));
            if (source.pullFromUrl) {
                attemptService.savePullSource(attempt, secretCipher.encrypt(source.pullUrl));
                // Pull initialization is a short control request; no upload worker is occupied.
                publishPrepared(detail, attempt, task, connection, media, adapter, token, source, payload);
                return;
            }
            final TkOpenTiktokPublishAttemptDO preparedAttempt = attempt;
            final UploadSource preparedSource = source;
            final ScheduledFuture<?> preparedHeartbeat = heartbeat;
            final String preparedToken = token;
            try {
                uploadExecutor.execute(() -> {
                    try { publishPrepared(detail, preparedAttempt, task, connection, media, adapter,
                            preparedToken, preparedSource, payload); }
                    finally {
                        preparedHeartbeat.cancel(false);
                        preparedSource.cleanup();
                    }
                });
                handedOff = true;
            } catch (RejectedExecutionException full) {
                // No remote init has been sent. Return ownership to the durable pending queue.
                attemptService.deferUnsent(detail, attempt);
            }
        } catch (Exception ex) {
            if (ex instanceof PullPreflightException && ((PullPreflightException) ex).retryable
                    && attempt != null && attemptService.deferPullPreflight(detail, attempt, ex.getMessage())) return;
            handleExecutionFailure(detail, attempt, ex, false, "PRE_INIT_FAILURE");
        } finally {
            if (!handedOff) {
                if (heartbeat != null) heartbeat.cancel(false);
                if (source != null) source.cleanup();
            }
        }
    }

    private void publishPrepared(TkOpenTiktokPublishDetailDO detail, TkOpenTiktokPublishAttemptDO attempt,
            TkOpenTiktokPublishTaskDO task, TkOpenTiktokConnectionDO connection, TkOpenTiktokMediaDO media,
            TkOpenPublishPlatformAdapter adapter, String token, UploadSource source, Map<String, Object> payload) {
        boolean initSent = false;
        String failureSource = "PRE_INIT_FAILURE";
        try {
            if (stopping) {
                attemptService.deferUnsent(detail, attempt);
                return;
            }
            if (requestBudget != null && !requestBudget.tryAcquireInit(adapter.applicationKey(), connection.getOpenId())) {
                attemptService.deferUnsent(detail, attempt);
                return;
            }
            // This fenced durable transition must succeed before contacting TikTok.
            attemptService.beginRemoteInit(attempt, LocalDateTime.now().minusMinutes(WORKER_LEASE_MINUTES));
            initSent = true;
            TkOpenPublishPlatformAdapter.PublishInitResult initialized = initPost(adapter, token, task, payload);
            if (initialized.isAccessTokenInvalid()) {
                // An explicit invalid-token rejection has no accepted publish; one refreshed request is safe.
                token = validAccessToken(connection, adapter, true);
                heartbeatOrRecover(attempt);
                if (requestBudget != null && !requestBudget.tryAcquireInit(adapter.applicationKey(), connection.getOpenId())) {
                    initSent = false;
                    failureSource = "INIT_REJECTED";
                    throw new IllegalStateException("TikTok initialization budget exhausted after explicit token rejection");
                }
                initialized = initPost(adapter, token, task, payload);
            }
            if (!initialized.isSuccess()) {
                if (isDefinitiveInitRejection(initialized.getErrorCode())) {
                    initSent = false;
                    failureSource = "INIT_REJECTED";
                }
                throw new IllegalStateException(StrUtil.blankToDefault(initialized.getFailReason(), "TikTok initialization response was inconclusive"));
            }
            if (StrUtil.isBlank(initialized.getPublishId())) {
                markRecoveryRequired(detail, attempt,
                        "Awaiting authoritative TikTok result: initialization returned no publish ID");
                return;
            }
            detail.setPublishId(initialized.getPublishId());
            String encryptedUrl = StrUtil.isBlank(initialized.getUploadUrl()) ? null : secretCipher.encrypt(initialized.getUploadUrl());
            // Journal first, so a process restart during database recovery retains the official response.
            try { responseJournal.save(detail, attempt, initialized.getPublishId(), encryptedUrl); }
            catch (RuntimeException journalFailure) {
                log.warn("[processDetail][detailId({}) response journal unavailable; direct DB persistence is the fallback]",
                        detail.getDetailId(), journalFailure);
            }
            persistResponse(detail, attempt, initialized.getPublishId(), encryptedUrl);
            responseJournal.remove(detail.getDetailId(), defaultInt(detail.getRetryCount()));
            if ("CONFIRMED_TERMINAL".equals(attempt.getPhase())) return;
            if (!source.pullFromUrl) {
                if (StrUtil.isBlank(initialized.getUploadUrl())) throw new IllegalStateException("platform upload URL is missing");
                attemptService.stage(attempt, "UPLOADING");
                String uploadAccessToken = token;
                adapter.uploadVideo(initialized.getUploadUrl(), source.file, media.getContentType(),
                        () -> heartbeatOrRecover(attempt),
                        deadline -> confirmedUploadProgress(uploadAccessToken, adapter, detail.getPublishId(),
                                source.size, deadline, connection.getOpenId()));
            }
            attemptService.stage(attempt, "PLATFORM_PROCESSING");
            String processingStatus = source.pullFromUrl ? "PROCESSING_DOWNLOAD" : "PROCESSING";
            detail.setTiktokStatus(processingStatus);
            int changed = detailMapper.update(null, processingUpdate(detail)
                    .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, processingStatus)
                    .set(TkOpenTiktokPublishDetailDO::getFailReason, null)
                    .set(TkOpenTiktokPublishDetailDO::getNextPollTime, LocalDateTime.now().plusSeconds(10))
                    .set(TkOpenTiktokPublishDetailDO::getLastSyncTime, LocalDateTime.now()));
            connectionMapper.updateById(new TkOpenTiktokConnectionDO().setId(connection.getId()).setLastPublishTime(LocalDateTime.now()));
            if (changed > 0) publishEvent(detail, task, "publish.processing");
        } catch (Exception ex) {
            handleExecutionFailure(detail, attempt, ex, initSent, failureSource);
        }
    }

    private void handleExecutionFailure(TkOpenTiktokPublishDetailDO detail, TkOpenTiktokPublishAttemptDO attempt,
                                        Exception ex, boolean initSent, String failureSource) {
            log.warn("[processDetail][detailId({}) phase({}) publishId({}) requires attention]",
                    detail.getDetailId(), attempt == null ? "CLAIM" : attempt.getPhase(), detail.getPublishId(), ex);
            if (attempt != null) {
                try {
                    attemptService.error(attempt, safeError(ex));
                    if (isUploadUrlExpired(ex)) {
                        if (attemptService.markUploadExpired(attempt, safeError(ex))
                                && !reconcileExpiredUpload(detail, attempt)) {
                            markRecoveryRequired(detail, attempt, "Upload URL expired; awaiting authoritative TikTok status before retry");
                        }
                        return;
                    }
                    if (initSent || StrUtil.isNotBlank(detail.getPublishId())) {
                        markRecoveryRequired(detail, attempt,
                                "Awaiting authoritative TikTok result; execution interrupted");
                    } else if (isLeaseLoss(ex) || ex instanceof org.springframework.dao.DataAccessException) {
                        // Local DB outages before init are restartable, not proof of a publishing failure.
                        markRecoveryRequired(detail, attempt,
                                "Preparing publish; local storage is temporarily unavailable");
                    } else {
                        terminalService.confirmLocal(detail, attempt.getOwnerToken(), "TikTok publish failed: " + safeError(ex), failureSource);
                    }
                } catch (Exception persistenceFailure) {
                    log.error("[processDetail][detailId({}) cannot persist recovery; next scan will retry]", detail.getDetailId(), persistenceFailure);
                }
            }
    }

    private ScheduledFuture<?> startHeartbeat(TkOpenTiktokPublishAttemptDO attempt) {
        return heartbeats.scheduleAtFixedRate(() -> {
            try { attemptService.heartbeat(attempt); }
            catch (Exception ex) {
                log.warn("[heartbeat][detailId({}) unable to renew execution; durable recovery will be attempted]",
                        attempt.getDetailId());
                try {
                    attemptService.recoverHeartbeatFailure(attempt,
                            "Worker heartbeat failed; durable recovery will verify the TikTok result");
                } catch (Exception recoveryFailure) {
                    log.error("[heartbeat][detailId({}) recovery marker unavailable; watchdog will retry]",
                            attempt.getDetailId(), recoveryFailure);
                }
            }
        }, 20, 20, TimeUnit.SECONDS);
    }

    private void heartbeatOrRecover(TkOpenTiktokPublishAttemptDO attempt) {
        try {
            attemptService.heartbeat(attempt);
        } catch (RuntimeException failure) {
            try {
                attemptService.recoverHeartbeatFailure(attempt,
                        "Worker heartbeat failed during upload; durable recovery will verify the TikTok result");
            } catch (Exception recoveryFailure) {
                log.error("[heartbeat][detailId({}) upload recovery marker unavailable]",
                        attempt == null ? null : attempt.getDetailId(), recoveryFailure);
            }
            throw failure;
        }
    }

    private boolean isLeaseLoss(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && (message.contains("lease or record changed")
                    || message.contains("Execution ownership changed")
                    || message.contains("Execution changed"))) return true;
            current = current.getCause();
        }
        return false;
    }

    private void persistResponse(TkOpenTiktokPublishDetailDO detail, TkOpenTiktokPublishAttemptDO attempt,
                                 String publishId, String uploadUrlCipher) {
        RuntimeException last = null;
        for (int retry = 0; retry < 3; retry++) {
            try { attemptService.saveResponse(detail, attempt, publishId, uploadUrlCipher); return; }
            catch (RuntimeException ex) {
                last = ex;
                if (retry < 2) {
                    try { Thread.sleep(200L * (retry + 1)); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
                }
            }
        }
        throw last;
    }

    private static boolean isDefinitiveInitRejection(String errorCode) {
        return StrUtil.equalsAny(errorCode, "access_token_invalid", "scope_not_authorized", "invalid_param",
                "spam_risk_too_many_posts", "spam_risk_user_banned_from_posting", "reached_active_user_cap",
                "unaudited_client_can_only_post_to_private_accounts", "url_ownership_unverified",
                "privacy_level_option_mismatch", "spam_risk_too_many_pending_share", "rate_limit_exceeded");
    }

    private String safeError(Exception ex) {
        // URLs can contain credentials. Keep the exception type and sanitized text in execution records.
        return StrUtil.maxLength(StrUtil.blankToDefault(ex.getMessage(), ex.getClass().getSimpleName())
                .replaceAll("https?://\\S+", "[URL]"), 1000);
    }

    private String fileSha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b & 255));
        return hex.toString();
    }

    private void syncDetail(TkOpenTiktokPublishDetailDO detail) {
        syncDetail(detail, true);
    }

    private void syncDetail(TkOpenTiktokPublishDetailDO detail, boolean allowRecovery) {
        TkOpenTiktokPublishAttemptDO attempt = null;
        try {
            attempt = attemptService.current(detail);
            if (attempt != null && attempt.getNextReconcileTime() != null
                    && attempt.getNextReconcileTime().isAfter(LocalDateTime.now())) {
                return;
            }
            TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(detail.getClientId(), detail.getConnectionId());
            if (connection == null || StrUtil.isBlank(detail.getPublishId())) return;
            TkOpenPublishPlatformAdapter adapter = platform(connection, detail);
            if (requestBudget != null && !requestBudget.tryAcquireStatus(adapter.applicationKey(), connection.getOpenId())) return;
            String token = validAccessToken(connection, adapter, false);
            TkOpenPublishPlatformAdapter.PublishStatusResult status = adapter.fetchPostStatus(token, detail.getPublishId());
            if (status.isAccessTokenInvalid()) {
                if (requestBudget != null && !requestBudget.tryAcquireStatus(adapter.applicationKey(), connection.getOpenId())) return;
                status = adapter.fetchPostStatus(validAccessToken(connection, adapter, true), detail.getPublishId());
            }
            if (!status.isSuccess()) throw new IllegalStateException(status.getFailReason());
            String postId = status.getPublicPostIds() == null || status.getPublicPostIds().isEmpty() ? null : status.getPublicPostIds().get(0);
            if (isSuccess(status.getStatus()) || isFailed(status.getStatus())) {
                terminalService.confirm(detail, status.getStatus(), postId, status.getFailReason(), "STATUS_API");
            } else if (attempt != null && "UPLOAD_URL_EXPIRED".equals(attempt.getPhase())) {
                if (allowRecovery) applyExpiredUploadStatus(detail, attempt, status);
                else markRecoveryRequired(detail, attempt, "Upload URL expired; queued for background reconciliation");
            } else {
                attemptService.clearReconcileBackoff(attempt);
                detailMapper.update(null, processingUpdate(detail)
                        .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, status.getStatus())
                        .set(status.getDownloadedBytes() != null, TkOpenTiktokPublishDetailDO::getDownloadedBytes,
                                status.getDownloadedBytes() == null ? 0L : Math.max(0L, status.getDownloadedBytes()))
                        .set(TkOpenTiktokPublishDetailDO::getFailReason, null)
                        .set(TkOpenTiktokPublishDetailDO::getLastSyncTime, LocalDateTime.now()));
                if ("PROCESSING_UPLOAD".equals(status.getStatus()) && status.getUploadedBytes() != null) {
                    if (allowRecovery) resumeUpload(detail);
                    else markRecoveryRequired(detail, attempt, "Upload recovery queued for background reconciliation");
                }
            }
        } catch (Exception ex) {
            log.warn("[syncDetail][detailId({}) status query deferred: {}]", detail.getDetailId(), safeError(ex));
            attemptService.error(attempt, safeError(ex));
            detailMapper.update(null, processingUpdate(detail)
                    .set(TkOpenTiktokPublishDetailDO::getLastSyncTime, LocalDateTime.now()));
        }
    }

    private void resumeUpload(TkOpenTiktokPublishDetailDO detail) {
        if (stopping) return;
        String recoveryKey = recoveryKey(detail);
        if (!inFlightRecoveryKeys.add(recoveryKey)) return;
        try {
            recoveryExecutor.execute(() -> {
                TkOpenTiktokPublishAttemptDO attempt = null;
                UploadSource source = null;
                ScheduledFuture<?> heartbeat = null;
                try {
                    TkOpenTiktokPublishDetailDO currentDetail = detailMapper.selectByClientAndDetailId(
                            detail.getClientId(), detail.getDetailId());
                    if (currentDetail == null || !sameRetry(detail, currentDetail)
                            || !"PROCESSING".equals(currentDetail.getStatus())
                            || StrUtil.isBlank(currentDetail.getPublishId())) return;
                    attempt = attemptService.claimUpload(currentDetail,
                            LocalDateTime.now().minusMinutes(WORKER_LEASE_MINUTES));
                    if (attempt == null) return;
                    heartbeat = startHeartbeat(attempt);
                    TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskId(
                            currentDetail.getClientId(), currentDetail.getTaskId());
                    TkOpenTiktokMediaDO media = task == null ? null : mediaMapper.selectByClientAndMediaId(
                            currentDetail.getClientId(), task.getMediaId());
                    if (media == null || !"FILE_UPLOAD".equals(attempt.getUploadSource())) {
                        throw new IllegalStateException("Original upload material is unavailable for same-session recovery");
                    }
                    source = resolveSource(media, null);
                    if (!Objects.equals(source.size, attempt.getFileSize()) || !Objects.equals(fileSha256(source.file), attempt.getFileSha256()))
                        throw new IllegalStateException("Recovery media differs from the original upload");
                    TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(
                            currentDetail.getClientId(), currentDetail.getConnectionId());
                    TkOpenPublishPlatformAdapter adapter = platform(connection, detail);
                    requireStatusBudget(adapter, connection.getOpenId());
                    String uploadAccessToken = validAccessToken(connection, adapter, false);
                    TkOpenPublishPlatformAdapter.PublishStatusResult current = adapter.fetchPostStatus(
                            uploadAccessToken, currentDetail.getPublishId());
                    if (current.isSuccess() && "PROCESSING_UPLOAD".equals(current.getStatus()) && current.getUploadedBytes() != null) {
                        heartbeatOrRecover(attempt);
                        TkOpenTiktokPublishAttemptDO activeAttempt = attempt;
                        adapter.resumeUploadVideo(secretCipher.decrypt(attempt.getUploadUrlCipher()), source.file,
                                media.getContentType(), current.getUploadedBytes(), () -> heartbeatOrRecover(activeAttempt),
                                deadline -> confirmedUploadProgress(uploadAccessToken, adapter, currentDetail.getPublishId(),
                                        activeAttempt.getFileSize(), deadline, connection.getOpenId()));
                        attemptService.stage(attempt, "PLATFORM_PROCESSING");
                    } else if (current.isSuccess() && (isSuccess(current.getStatus()) || isFailed(current.getStatus()))) {
                        terminalService.confirm(currentDetail, current.getStatus(),
                                current.getPublicPostIds() == null || current.getPublicPostIds().isEmpty() ? null : current.getPublicPostIds().get(0),
                                current.getFailReason(), "STATUS_API");
                    }
                } catch (Exception ex) {
                    try {
                        attemptService.error(attempt, safeError(ex));
                        if (isUploadUrlExpired(ex)) {
                            if (attemptService.markUploadExpired(attempt, safeError(ex))) reconcileExpiredUpload(detail, attempt);
                            return;
                        }
                    }
                    catch (Exception ignored) { log.error("[resumeUpload][detailId({}) recovery record unavailable]", detail.getDetailId()); }
                    log.warn("[resumeUpload][detailId({}) same-session upload deferred: {}]", detail.getDetailId(), safeError(ex));
                } finally {
                    if (heartbeat != null) heartbeat.cancel(false);
                    if (source != null) source.cleanup();
                    inFlightRecoveryKeys.remove(recoveryKey);
                }
            });
        } catch (RejectedExecutionException ex) {
            inFlightRecoveryKeys.remove(recoveryKey);
            log.debug("[resumeUpload][detailId({}) retained for next recovery scan]", detail.getDetailId());
        }
    }

    private Long confirmedUploadProgress(String accessToken, TkOpenPublishPlatformAdapter adapter,
                                         String publishId, long fileSize, long deadlineNanos, String openId) {
        requireStatusBudget(adapter, openId);
        return confirmedUploadProgress(accessToken, adapter, publishId, fileSize, deadlineNanos);
    }

    private void requireStatusBudget(TkOpenPublishPlatformAdapter adapter, String openId) {
        if (requestBudget != null && !requestBudget.tryAcquireStatus(adapter.applicationKey(), openId))
            throw new IllegalStateException("TikTok status query deferred by shared request budget");
    }

    private Long confirmedUploadProgress(String accessToken, TkOpenPublishPlatformAdapter adapter,
                                         String publishId, long fileSize, long deadlineNanos) {
        TkOpenPublishPlatformAdapter.PublishStatusResult current = adapter.fetchPostStatus(
                accessToken, publishId, deadlineNanos);
        if (current == null || !current.isSuccess()) {
            throw new IllegalStateException("TikTok upload progress query was not confirmed");
        }
        if (isSuccess(current.getStatus())) return fileSize;
        if (!"PROCESSING_UPLOAD".equals(current.getStatus())) {
            throw new IllegalStateException("TikTok upload state changed; awaiting authoritative status reconciliation");
        }
        return current.getUploadedBytes();
    }

    private boolean reconcileExpiredUpload(TkOpenTiktokPublishDetailDO detail,
                                           TkOpenTiktokPublishAttemptDO attempt) {
        try {
            if (attempt == null) return false;
            TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(
                    detail.getClientId(), detail.getConnectionId());
            if (connection == null || StrUtil.isBlank(detail.getPublishId())) return false;
            TkOpenPublishPlatformAdapter adapter = platform(connection, detail);
            requireStatusBudget(adapter, connection.getOpenId());
            TkOpenPublishPlatformAdapter.PublishStatusResult status = adapter.fetchPostStatus(
                    validAccessToken(connection, adapter, false), detail.getPublishId());
            if (status.isAccessTokenInvalid()) {
                requireStatusBudget(adapter, connection.getOpenId());
                status = adapter.fetchPostStatus(validAccessToken(connection, adapter, true), detail.getPublishId());
            }
            return applyExpiredUploadStatus(detail, attempt, status);
        } catch (Exception statusError) {
            log.warn("[reconcileExpiredUpload][detailId({}) status query deferred: {}]",
                    detail.getDetailId(), safeError(statusError));
            return false;
        }
    }

    private boolean applyExpiredUploadStatus(TkOpenTiktokPublishDetailDO detail,
                                            TkOpenTiktokPublishAttemptDO attempt,
                                            TkOpenPublishPlatformAdapter.PublishStatusResult status) {
            if (attempt == null || !status.isSuccess()) return false;
            String postId = status.getPublicPostIds() == null || status.getPublicPostIds().isEmpty()
                    ? null : status.getPublicPostIds().get(0);
            if (isSuccess(status.getStatus()) || isFailed(status.getStatus())) {
                return terminalService.confirm(detail, status.getStatus(), postId,
                        status.getFailReason(), "STATUS_API");
            }
            if ("PROCESSING_UPLOAD".equals(status.getStatus()) && status.getUploadedBytes() != null) {
                String reason = StrUtil.format(
                        "TikTok publish failed: upload URL expired after {} of {} bytes",
                        status.getUploadedBytes(), attempt.getFileSize());
                TkOpenTiktokPublishAttemptService.ExpiredUploadDecision decision =
                        attemptService.requeueExpiredUpload(detail, attempt, status.getUploadedBytes(),
                                reason, Math.max(0, uploadUrlMaxRetries));
                if (decision == TkOpenTiktokPublishAttemptService.ExpiredUploadDecision.REQUEUED) {
                    submitAfterCommit(detail.getClientId(), detail.getTaskId());
                    return true;
                }
                if (decision == TkOpenTiktokPublishAttemptService.ExpiredUploadDecision.RETRY_EXHAUSTED) {
                    return terminalService.confirmUploadExpired(
                            detail, attempt.getOwnerToken(), status.getUploadedBytes(), reason);
                }
            }
            return false;
    }

    private boolean isUploadUrlExpired(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof TkTiktokApiClient.UploadException) {
                return ((TkTiktokApiClient.UploadException) current).isUploadUrlExpired();
            }
            current = current.getCause();
        }
        return false;
    }

    private LambdaUpdateWrapper<TkOpenTiktokPublishDetailDO> processingUpdate(TkOpenTiktokPublishDetailDO detail) {
        LambdaUpdateWrapper<TkOpenTiktokPublishDetailDO> update = Wrappers.lambdaUpdate(TkOpenTiktokPublishDetailDO.class)
                .eq(TkOpenTiktokPublishDetailDO::getId, detail.getId())
                .eq(TkOpenTiktokPublishDetailDO::getStatus, "PROCESSING")
                .apply("COALESCE(retry_count,0) = {0}", defaultInt(detail.getRetryCount()));
        if (StrUtil.isNotBlank(detail.getPublishId())) {
            update.eq(TkOpenTiktokPublishDetailDO::getPublishId, detail.getPublishId());
        } else update.isNull(TkOpenTiktokPublishDetailDO::getPublishId);
        return update;
    }

    private boolean recoverInterruptedInitialization(TkOpenTiktokPublishDetailDO detail, LocalDateTime deadline) {
        if (attemptService.recoverUnsent(detail, deadline)) return true;
        TkOpenTiktokPublishAttemptDO attempt = attemptService.current(detail);
        if (TkOpenTiktokPublishAttemptService.active(attempt, LocalDateTime.now().minusMinutes(WORKER_LEASE_MINUTES))) return false;
        String reason = "Awaiting authoritative TikTok result: publish initialization was interrupted";
        int updated = detailMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishDetailDO.class)
                .eq(TkOpenTiktokPublishDetailDO::getId, detail.getId())
                .eq(TkOpenTiktokPublishDetailDO::getStatus, "PROCESSING")
                .isNull(TkOpenTiktokPublishDetailDO::getPublishId)
                .and(wrapper -> wrapper.isNull(TkOpenTiktokPublishDetailDO::getLastSyncTime)
                        .or().le(TkOpenTiktokPublishDetailDO::getLastSyncTime, deadline))
                .set(TkOpenTiktokPublishDetailDO::getStatus, "PROCESSING")
                .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, "RECOVERY_REQUIRED")
                .set(TkOpenTiktokPublishDetailDO::getFailReason, reason)
                .set(TkOpenTiktokPublishDetailDO::getLastSyncTime, LocalDateTime.now()));
        if (updated <= 0) {
            return false;
        }
        detail.setStatus("PROCESSING");
        detail.setTiktokStatus("RECOVERY_REQUIRED");
        detail.setFailReason(reason);
        detail.setLastSyncTime(LocalDateTime.now());
        log.warn("[recoverInterruptedInitialization][detailId({}) requires verification; automatic republish blocked]",
                detail.getDetailId());
        return true;
    }

    private boolean reconcileRecoveryDetail(TkOpenTiktokPublishDetailDO detail) {
        try {
            if (StrUtil.isNotBlank(detail.getPublishId())) {
                syncDetail(detail);
                return true;
            }
            if (attemptService.recoverUnsent(detail, LocalDateTime.now().minusMinutes(WORKER_LEASE_MINUTES))) return true;
            // Absence from video.list cannot distinguish private, moderated, delayed or failed posts.
            TkOpenTiktokPublishAttemptDO attempt = attemptService.current(detail);
            if (!TkOpenTiktokPublishAttemptService.active(attempt,
                    LocalDateTime.now().minusMinutes(WORKER_LEASE_MINUTES))) {
                attemptService.error(attempt, "Awaiting authoritative TikTok result: publish initialization was interrupted");
            }
            detailMapper.update(null, processingUpdate(detail)
                    .set(TkOpenTiktokPublishDetailDO::getLastSyncTime, LocalDateTime.now()));
        } catch (Exception ex) {
            log.warn("[reconcileRecoveryDetail][detailId({}) will retry]", detail.getDetailId(), ex);
        }
        return false;
    }

    private void markRecoveryRequired(TkOpenTiktokPublishDetailDO detail, String reason) {
        markRecoveryRequired(detail, null, reason);
    }

    private void markRecoveryRequired(TkOpenTiktokPublishDetailDO detail,
                                      TkOpenTiktokPublishAttemptDO attempt, String reason) {
        LambdaUpdateWrapper<TkOpenTiktokPublishDetailDO> update = processingUpdate(detail);
        if (attempt != null) {
            update.apply("EXISTS (SELECT 1 FROM tk_open_tiktok_publish_attempt a"
                    + " WHERE a.detail_id = {0} AND a.attempt_no = COALESCE(tk_open_tiktok_publish_detail.retry_count, 0)"
                    + " AND a.owner_token = {1} AND a.deleted = 0)",
                    detail.getDetailId(), attempt.getOwnerToken());
        }
        int changed = detailMapper.update(null, update
                .set(TkOpenTiktokPublishDetailDO::getTiktokStatus, "RECOVERY_REQUIRED")
                .set(TkOpenTiktokPublishDetailDO::getFailReason, StrUtil.maxLength(reason, 1000))
                .set(TkOpenTiktokPublishDetailDO::getLastSyncTime, LocalDateTime.now()));
        if (changed == 0) return;
        detail.setStatus("PROCESSING").setTiktokStatus("RECOVERY_REQUIRED").setFailReason(reason).setLastSyncTime(LocalDateTime.now());
    }

    private String validAccessToken(TkOpenTiktokConnectionDO connection,
                                    TkOpenPublishPlatformAdapter adapter, boolean force) {
        return connectionTokenService.getValidAccessToken(connection, adapter, force);
    }

    private Map<String, Object> buildPayload(TkOpenTiktokPublishTaskDO task, TkOpenTiktokMediaDO media,
                                             TkOpenPublishPlatformAdapter.CreatorCapabilities creator, UploadSource source) {
        Map<String, Object> post = new LinkedHashMap<>();
        String text = StrUtil.blankToDefault(task.getTitle(), "TikTok video");
        if (StrUtil.isNotBlank(task.getCaption()) && !task.getCaption().equals(task.getTitle())) text += "\n" + task.getCaption();
        post.put("title", text);
        post.put("privacy_level", resolvePrivacy(task.getPrivacyLevel(), creator.getPrivacyLevelOptions()));
        post.put("disable_comment", creator.isCommentDisabled() || !Boolean.TRUE.equals(task.getAllowComment()));
        post.put("disable_duet", creator.isDuetDisabled() || !Boolean.TRUE.equals(task.getAllowDuet()));
        post.put("disable_stitch", creator.isStitchDisabled() || !Boolean.TRUE.equals(task.getAllowStitch()));
        post.put("video_cover_timestamp_ms", media.getCoverTimestampMs() == null ? 1000 : media.getCoverTimestampMs());
        post.put("brand_content_toggle", Boolean.TRUE.equals(task.getBrandContent()));
        post.put("brand_organic_toggle", Boolean.TRUE.equals(task.getCommercialContent()));
        post.put("is_aigc", Boolean.TRUE.equals(task.getAigcContent()));
        Map<String, Object> sourceInfo = new LinkedHashMap<>();
        sourceInfo.put("source", source.pullFromUrl ? "PULL_FROM_URL" : "FILE_UPLOAD");
        if (source.pullFromUrl) sourceInfo.put("video_url", source.pullUrl);
        else {
            sourceInfo.put("video_size", source.size);
            sourceInfo.put("chunk_size", source.chunkSize);
            sourceInfo.put("total_chunk_count", source.totalChunks);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("post_info", post); payload.put("source_info", sourceInfo);
        return payload;
    }

    private UploadSource resolveSource(TkOpenTiktokMediaDO media, String verifiedDomain) throws Exception {
        if (StrUtil.isNotBlank(media.getScheduledLocalPath())) {
            Path scheduled = java.nio.file.Paths.get(media.getScheduledLocalPath()).toAbsolutePath().normalize();
            if (Files.isRegularFile(scheduled)) return UploadSource.file(scheduled, false);
        }
        if (isVerifiedPullUrl(media.getFileUrl(), verifiedDomain))
            return UploadSource.pull(media.getFileUrl(), media.getFileSize() == null ? 0L : media.getFileSize());
        if (mediaService != null && (StrUtil.isBlank(media.getUploadMode())
                || "REMOTE".equalsIgnoreCase(media.getUploadMode()))) {
            mediaService.prepareForScheduledPublish(media);
            if (StrUtil.isNotBlank(media.getScheduledLocalPath())) {
                Path scheduled = java.nio.file.Paths.get(media.getScheduledLocalPath()).toAbsolutePath().normalize();
                if (Files.isRegularFile(scheduled)) return UploadSource.file(scheduled, false);
            }
            throw new IllegalStateException("scheduled media local copy is unavailable");
        }
        if ("READY".equals(media.getScheduledDownloadStatus())) {
            throw new IllegalStateException("scheduled media local copy is unavailable");
        }
        Optional<Path> local = localStorageService == null ? Optional.empty()
                : localStorageService.resolveLocalPath(media.getFileUrl());
        if (local.isPresent()) return UploadSource.file(local.get(), false);
        URI remoteUrl = TkOpenTiktokMediaService.validateRemoteVideoUrl(media.getFileUrl());
        Path temporary = Files.createTempFile("tk-open-publish-", "." + TkOpenTiktokMediaService.normalizeExtension(media.getFileName()));
        try {
            TkTiktokMediaTransfer.download(remoteUrl.toString(), temporary, UploadSource.MAX_VIDEO_SIZE);
        } catch (Exception ex) {
            Files.deleteIfExists(temporary); throw ex;
        }
        return UploadSource.file(temporary, true);
    }

    private UploadSource resolveSource(TkOpenTiktokMediaDO media, String verifiedDomain,
                                       Long accountId, boolean preferPull) throws Exception {
        if (!preferPull || pullSourceResolver == null) return resolveSource(media, null);
        TkTiktokPullSourceResolver.PullDecision decision =
                pullSourceResolver.resolve(media.getFileUrl(), accountId, verifiedDomain);
        if (decision.isEligible()) return UploadSource.pull(decision.getPullUrl(), decision.getFileSize());
        log.info("[resolveSource][mediaId({}) using FILE_UPLOAD; pull precheck({})]",
                media.getMediaId(), decision.getReasonCode());
        // A failed pull preflight must not re-enter the legacy verified-URL shortcut.
        return resolveSource(media, null);
    }

    private UploadSource resolvePreparedSource(TkOpenTiktokMediaDO media, String clientId, String verifiedDomain, Long accountId) {
        String url = filePreparationService.prepareOpen(media, clientId);
        TkTiktokPullSourceResolver.PullDecision decision = "PHOTO".equals(media.getMediaType())
                ? pullSourceResolver.resolvePhotoStrict(url, accountId, verifiedDomain)
                : pullSourceResolver.resolveStrict(url, accountId, verifiedDomain);
        if (decision == null) throw new PullPreflightException("PULL_RESOLVER_UNAVAILABLE", false);
        if (!decision.isEligible()) throw new PullPreflightException(decision.getReasonCode(), "PULL_TEMPORARILY_UNAVAILABLE".equals(decision.getReasonCode()));
        if (media.getFileSize() != null && media.getFileSize() > 0 && media.getFileSize() != decision.getFileSize())
            throw new PullPreflightException("PULL_FILE_SIZE_CHANGED", false);
        return UploadSource.pull(decision.getPullUrl(), decision.getFileSize());
    }

    private UploadSource resolveStrictSource(TkOpenTiktokMediaDO media, String verifiedDomain, Long accountId) {
        if (pullSourceResolver == null) throw new PullPreflightException("PULL_RESOLVER_UNAVAILABLE", false);
        String url = mediaService == null ? media.getFileUrl()
                : mediaService.resolvePullReadUrl(media, pullSourceResolver.pullBaseUrl());
        TkTiktokPullSourceResolver.PullDecision decision = "PHOTO".equals(media.getMediaType())
                ? pullSourceResolver.resolvePhotoStrict(url, accountId, verifiedDomain)
                : pullSourceResolver.resolveStrict(url, accountId, verifiedDomain);
        if (decision == null) throw new PullPreflightException("PULL_RESOLVER_UNAVAILABLE", false);
        if (!decision.isEligible()) throw new PullPreflightException(decision.getReasonCode(),
                "PULL_TEMPORARILY_UNAVAILABLE".equals(decision.getReasonCode()));
        if (media.getFileSize() != null && media.getFileSize() > 0 && media.getFileSize() != decision.getFileSize())
            throw new PullPreflightException("PULL_FILE_SIZE_CHANGED", false);
        return UploadSource.pull(decision.getPullUrl(), decision.getFileSize());
    }

    private void validatePullSchedule(TkOpenTiktokMediaDO media, TkOpenTiktokScheduleTimeService.ScheduleTime schedule) {
        if (media == null) throw TkOpenApiException.notFound("MEDIA_NOT_FOUND", "media does not exist");
        if (mediaService != null && mediaService.canRefreshPullAuthorization(media)) return;
        long minimumValidity = Math.max(0L, schedule.instant().getEpochSecond() - Instant.now().getEpochSecond())
                + TkTiktokPullSourceResolver.MIN_PULL_VALIDITY_SECONDS;
        String failure = TkTiktokPullSourceResolver.lifetimeFailure(media.getFileUrl(), minimumValidity);
        if (failure != null) throw TkOpenApiException.badRequest(failure,
                "视频链接无法覆盖计划发布时间，请提供有效期更长的链接或上传受控 OSS 素材");
    }

    private static class PullPreflightException extends IllegalStateException {
        private final boolean retryable;
        PullPreflightException(String code, boolean retryable) {
            super("OSS 直拉预检失败 [" + code + "]，未切换为本地上传");
            this.retryable = retryable;
        }
    }

    private void refreshSummary(String clientId, String taskId) {
        TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskId(clientId, taskId);
        if (task == null) return;
        List<TkOpenTiktokPublishDetailDO> details = detailMapper.selectList(new cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX<TkOpenTiktokPublishDetailDO>()
                .eq(TkOpenTiktokPublishDetailDO::getClientId, clientId)
                .eq(TkOpenTiktokPublishDetailDO::getTaskId, taskId).last("FOR UPDATE"));
        int success = (int) details.stream().filter(item -> "SUCCESS".equals(item.getStatus())).count();
        int failed = (int) details.stream().filter(item -> "FAILED".equals(item.getStatus())).count();
        int pending = details.size() - success - failed;
        String status = pending > 0 ? "PROCESSING" : failed == 0 ? "SUCCESS" : success > 0 ? "PARTIAL_SUCCESS" : "FAILED";
        task.setSuccessCount(success); task.setFailedCount(failed); task.setPendingCount(pending); task.setStatus(status);
        taskMapper.updateById(task);
    }

    private void publishEvent(TkOpenTiktokPublishDetailDO detail, TkOpenTiktokPublishTaskDO task, String type) {
        if (callbackService == null) return;
        if ("publish.processing".equals(type)) {
            callbackService.enqueue(detail.getClientId(), type, "PUBLISH_DETAIL", detail.getDetailId(),
                    buildPublishEventPayload(detail, task));
        } else {
            callbackService.enqueueOnce(detail.getClientId(), type, "PUBLISH_DETAIL", detail.getDetailId(),
                    buildPublishEventPayload(detail, task), defaultInt(detail.getRetryCount()));
        }
    }

    private void cleanupScheduledMediaAfterCommit(String clientId, String mediaId) {
        if (mediaService == null) return;
        Runnable cleanup = () -> {
            try {
                mediaService.cleanupScheduledPublishMedia(clientId, mediaId);
            } catch (Exception ex) {
                log.warn("[cleanupScheduledMedia][clientId({}) mediaId({}) deferred]", clientId, mediaId, ex);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { cleanup.run(); }
            });
        } else {
            cleanup.run();
        }
    }

    private void cleanupTaskMediaAfterCommit(TkOpenTiktokPublishTaskDO task) {
        if (task == null) return;
        if (isPhoto(task) && taskMediaMapper != null) {
            for (TkOpenTiktokPublishTaskMediaDO association
                    : taskMediaMapper.selectByClientAndTaskId(task.getClientId(), task.getTaskId())) {
                cleanupScheduledMediaAfterCommit(task.getClientId(), association.getMediaId());
            }
        } else {
            cleanupScheduledMediaAfterCommit(task.getClientId(), task.getMediaId());
        }
    }

    private Map<String, Object> buildPublishEventPayload(TkOpenTiktokPublishDetailDO detail,
                                                          TkOpenTiktokPublishTaskDO task) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", task.getTaskId()); payload.put("detailId", detail.getDetailId());
        payload.put("mediaType", normalizeMediaType(task.getMediaType()));
        payload.put("photoCount", isPhoto(task) && taskMediaMapper != null
                ? taskMediaMapper.selectByClientAndTaskId(task.getClientId(), task.getTaskId()).size() : 0);
        payload.put("connectionId", detail.getConnectionId()); payload.put("externalRequestId", task.getExternalRequestId());
        payload.put("status", detail.getStatus()); payload.put("publishId", detail.getPublishId());
        payload.put("publicPostId", detail.getPublicPostId());
        payload.put("publishUrl", detail.getPublishUrl()); payload.put("failReason", detail.getFailReason());
        return payload;
    }

    private TkOpenTiktokPublishVO.TaskResp resolveIdempotentResult(String clientId, String hash,
                                                                   TkOpenApiIdempotencyDO existing,
                                                                   boolean lockingRead) {
        if (!hash.equals(existing.getRequestHash()))
            throw TkOpenApiException.conflict("IDEMPOTENCY_KEY_CONFLICT", "Idempotency-Key was used with a different request");
        TkOpenTiktokPublishTaskDO task = lockingRead
                ? taskMapper.selectByClientAndTaskIdForUpdate(clientId, existing.getResourceId())
                : taskMapper.selectByClientAndTaskId(clientId, existing.getResourceId());
        if (task == null) throw TkOpenApiException.unavailable("IDEMPOTENCY_RESULT_UNAVAILABLE", "idempotent result is unavailable");
        return toTaskResp(task);
    }

    static void validatePublishRequest(TkOpenTiktokPublishVO.TaskCreateReq request) {
        if (request == null) {
            throw TkOpenApiException.badRequest("PUBLISH_REQUEST_REQUIRED", "publish request is required");
        }
        String mediaType = normalizeMediaType(request.getMediaType());
        request.setMediaType(mediaType);
        if ("VIDEO".equals(mediaType)) {
            if (request.getCaption() != null && request.getCaption().length() > 2200)
                throw TkOpenApiException.badRequest("VIDEO_CAPTION_TOO_LONG", "VIDEO caption exceeds 2200 UTF-16 code units");
            if (StrUtil.isBlank(request.getMediaId())) {
                throw TkOpenApiException.badRequest("VIDEO_MEDIA_REQUIRED", "VIDEO publish requires mediaId");
            }
            if (request.getPhotoMediaIds() != null && !request.getPhotoMediaIds().isEmpty()) {
                throw TkOpenApiException.badRequest("VIDEO_PHOTO_MEDIA_CONFLICT",
                        "VIDEO publish cannot include photoMediaIds");
            }
            if (request.getPhotoCoverIndex() != null || request.getAutoAddMusic() != null) {
                throw TkOpenApiException.badRequest("VIDEO_PHOTO_OPTIONS_UNSUPPORTED",
                        "photo options are not supported for VIDEO");
            }
            return;
        }
        if (!"PHOTO".equals(mediaType)) {
            throw TkOpenApiException.badRequest("MEDIA_TYPE_INVALID", "mediaType must be VIDEO or PHOTO");
        }
        if (StrUtil.isNotBlank(request.getMediaId())) {
            throw TkOpenApiException.badRequest("PHOTO_VIDEO_MEDIA_CONFLICT",
                    "PHOTO publish cannot include mediaId");
        }
        List<String> mediaIds = request.getPhotoMediaIds();
        if (mediaIds == null || mediaIds.isEmpty() || mediaIds.size() > 35
                || mediaIds.stream().anyMatch(StrUtil::isBlank)) {
            throw TkOpenApiException.badRequest("PHOTO_MEDIA_INVALID",
                    "PHOTO publish requires 1-35 photoMediaIds");
        }
        int coverIndex = request.getPhotoCoverIndex() == null ? 0 : request.getPhotoCoverIndex();
        request.setPhotoCoverIndex(coverIndex);
        if (coverIndex < 0 || coverIndex >= mediaIds.size()) {
            throw TkOpenApiException.badRequest("PHOTO_COVER_INVALID",
                    "photoCoverIndex is outside photoMediaIds");
        }
        if (request.getTitle() != null && request.getTitle().length() > 90) {
            throw TkOpenApiException.badRequest("PHOTO_TITLE_TOO_LONG",
                    "PHOTO title exceeds 90 UTF-16 code units");
        }
        if (request.getCaption() != null && request.getCaption().length() > 4000) {
            throw TkOpenApiException.badRequest("PHOTO_CAPTION_TOO_LONG",
                    "PHOTO caption exceeds 4000 UTF-16 code units");
        }
        if (Boolean.TRUE.equals(request.getAllowDuet())) {
            throw TkOpenApiException.badRequest("PHOTO_DUET_UNSUPPORTED", "PHOTO publish does not support duet");
        }
        if (Boolean.TRUE.equals(request.getAllowStitch())) {
            throw TkOpenApiException.badRequest("PHOTO_STITCH_UNSUPPORTED", "PHOTO publish does not support stitch");
        }
        if (Boolean.TRUE.equals(request.getAutoAddMusic()) && !"DIRECT_POST".equals(request.getPostMode())) {
            throw TkOpenApiException.badRequest("PHOTO_MUSIC_MODE_UNSUPPORTED",
                    "autoAddMusic requires DIRECT_POST");
        }
    }

    private List<TkOpenTiktokMediaDO> requirePhotoMedia(String clientId, List<String> mediaIds) {
        List<TkOpenTiktokMediaDO> result = new ArrayList<>();
        for (String mediaId : mediaIds) {
            TkOpenTiktokMediaDO media = mediaMapper.selectByClientAndMediaId(clientId, mediaId);
            if (media == null) {
                throw TkOpenApiException.notFound("MEDIA_NOT_FOUND", "photo media does not exist");
            }
            if (!"READY".equals(media.getStatus())) {
                throw TkOpenApiException.badRequest("MEDIA_NOT_READY", "photo media is not ready");
            }
            if (!"PHOTO".equalsIgnoreCase(media.getMediaType())
                    || !"image/jpeg".equalsIgnoreCase(media.getContentType())) {
                throw TkOpenApiException.badRequest("PHOTO_MEDIA_TYPE_INVALID",
                        "photo media must be a READY final JPEG");
            }
            result.add(media);
        }
        return result;
    }

    private List<TkOpenTiktokMediaDO> loadTaskPhotoMedia(String clientId, String taskId) {
        if (taskMediaMapper == null) return Collections.emptyList();
        List<TkOpenTiktokMediaDO> result = new ArrayList<>();
        for (TkOpenTiktokPublishTaskMediaDO association : taskMediaMapper.selectByClientAndTaskId(clientId, taskId)) {
            TkOpenTiktokMediaDO media = mediaMapper.selectByClientAndMediaId(clientId, association.getMediaId());
            if (media == null || !"READY".equals(media.getStatus())
                    || !"PHOTO".equalsIgnoreCase(media.getMediaType())) {
                throw new IllegalStateException("ordered photo media is unavailable");
            }
            result.add(media);
        }
        return result;
    }

    private Map<String, Object> buildPhotoPayload(TkOpenTiktokPublishTaskDO task,
            TkOpenPublishPlatformAdapter.CreatorCapabilities creator, List<String> photoUrls) {
        Map<String, Object> post = new LinkedHashMap<>();
        post.put("title", StrUtil.blankToDefault(task.getTitle(), "TikTok photo post"));
        post.put("description", StrUtil.nullToEmpty(task.getCaption()));
        if (!"UPLOAD_TO_INBOX".equals(task.getPostMode())) {
            if (creator.getPrivacyLevelOptions() == null || !creator.getPrivacyLevelOptions().contains(task.getPrivacyLevel()))
                throw new IllegalArgumentException("Selected privacy level is unavailable for this TikTok account");
            post.put("privacy_level", task.getPrivacyLevel());
            post.put("disable_comment", creator.isCommentDisabled() || !Boolean.TRUE.equals(task.getAllowComment()));
            post.put("auto_add_music", Boolean.TRUE.equals(task.getAutoAddMusic()));
            post.put("brand_content_toggle", Boolean.TRUE.equals(task.getBrandContent()));
            post.put("brand_organic_toggle", Boolean.TRUE.equals(task.getCommercialContent()));
        }
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("source", "PULL_FROM_URL");
        source.put("photo_images", photoUrls);
        source.put("photo_cover_index", task.getPhotoCoverIndex() == null ? 0 : task.getPhotoCoverIndex());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("media_type", "PHOTO");
        payload.put("is_aigc", Boolean.TRUE.equals(task.getAigcContent()));
        payload.put("post_mode", "UPLOAD_TO_INBOX".equals(task.getPostMode())
                ? "MEDIA_UPLOAD" : "DIRECT_POST");
        payload.put("post_info", post);
        payload.put("source_info", source);
        return payload;
    }

    private TkOpenPublishPlatformAdapter.PublishInitResult initPost(TkOpenPublishPlatformAdapter adapter,
            String token, TkOpenTiktokPublishTaskDO task, Map<String, Object> payload) {
        return isPhoto(task) ? adapter.initPhotoPost(token, task.getPostMode(), payload)
                : adapter.initVideoPost(token, task.getPostMode(), payload);
    }

    private static boolean isPhoto(TkOpenTiktokPublishTaskDO task) {
        return task != null && "PHOTO".equalsIgnoreCase(task.getMediaType());
    }

    static void validatePhotoScope(String scopes, String postMode) {
        String required = "UPLOAD_TO_INBOX".equals(postMode) ? "video.upload" : "video.publish";
        if (scopes == null || !Arrays.asList(scopes.split("[,\\s]+" )).contains(required))
            throw TkOpenApiException.badRequest("PHOTO_SCOPE_REQUIRED", "PHOTO publishing requires " + required);
    }

    private static String normalizeMediaType(String mediaType) {
        return StrUtil.blankToDefault(mediaType, "VIDEO").trim().toUpperCase(Locale.ROOT);
    }

    static String requestHash(TkOpenTiktokPublishVO.TaskCreateReq request) {
        if (request != null && "VIDEO".equals(normalizeMediaType(request.getMediaType()))) {
            // Preserve digests of seven-day idempotency records created before PHOTO fields existed.
            Map<String, Object> legacy = JsonUtils.parseObject(JsonUtils.toJsonString(request), Map.class);
            legacy.remove("mediaType"); legacy.remove("photoMediaIds");
            legacy.remove("photoCoverIndex"); legacy.remove("autoAddMusic");
            return TkOpenApiSigner.sha256Hex(JsonUtils.toJsonString(legacy).getBytes(StandardCharsets.UTF_8));
        }
        return TkOpenApiSigner.sha256Hex(JsonUtils.toJsonString(request).getBytes(StandardCharsets.UTF_8));
    }

    static String requestHash(TkOpenTiktokPublishVO.QuickTaskCreateReq request) {
        return TkOpenApiSigner.sha256Hex(JsonUtils.toJsonString(request).getBytes(StandardCharsets.UTF_8));
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (StrUtil.isBlank(idempotencyKey)) {
            throw TkOpenApiException.badRequest("IDEMPOTENCY_KEY_REQUIRED", "Idempotency-Key header is required");
        }
        if (idempotencyKey.length() > 128) {
            throw TkOpenApiException.badRequest("IDEMPOTENCY_KEY_INVALID", "Idempotency-Key is too long");
        }
    }

    private void submitAfterCommit(String clientId, String taskId) {
        Runnable submit = () -> resumeStalePending(100);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { submit.run(); }
            });
        } else submit.run();
    }

    private void submitTask(String clientId, String taskId) {
        if (stopping) return;
        for (TkOpenTiktokPublishDetailDO detail : detailMapper.selectListByClientAndTaskId(clientId, taskId)) {
            if ("PENDING".equals(detail.getStatus())) submitDetail(detail);
        }
    }

    private boolean submitDetail(TkOpenTiktokPublishDetailDO detail) {
        if (stopping) return false;
        String detailKey = recoveryKey(detail);
        if (!inFlightDetailKeys.add(detailKey)) return false;
        try {
            executor.execute(() -> {
                try { if (!stopping) processDetail(detail); }
                finally { inFlightDetailKeys.remove(detailKey); }
            });
            return true;
        } catch (RejectedExecutionException ex) {
            inFlightDetailKeys.remove(detailKey);
            return false;
        }
    }

    private String recoveryKey(TkOpenTiktokPublishDetailDO detail) {
        return detail.getClientId() + "\n" + detail.getDetailId() + "\n" + defaultInt(detail.getRetryCount());
    }

    private boolean sameRetry(TkOpenTiktokPublishDetailDO expected, TkOpenTiktokPublishDetailDO current) {
        return defaultInt(expected.getRetryCount()) == defaultInt(current.getRetryCount());
    }

    public int recoverJournal(int limit) {
        return responseJournal.replay(limit, detailMapper, attemptService);
    }

    private TkOpenTiktokPublishTaskDO requireTask(String clientId, String taskId) {
        TkOpenTiktokPublishTaskDO task = taskMapper.selectByClientAndTaskId(clientId, taskId);
        if (task == null) throw TkOpenApiException.notFound("PUBLISH_TASK_NOT_FOUND", "publish task does not exist");
        return task;
    }

    private String currentClient() { return TkOpenApiContext.getRequiredPrincipal().getClientId(); }
    private TkOpenPublishPlatformAdapter platform(TkOpenTiktokConnectionDO connection) {
        return TkOpenTiktokPlatformAdapter.onChannel(platformRegistry.getRequired("TIKTOK"), connection.getChannelId());
    }

    private TkOpenPublishPlatformAdapter platform(TkOpenTiktokConnectionDO connection, TkOpenTiktokPublishDetailDO detail) {
        if (!TkTiktokChannelService.stored(connection.getChannelId()).equals(TkTiktokChannelService.stored(detail.getChannelId()))) {
            throw new IllegalStateException("TikTok connection does not match the publishing channel");
        }
        return platform(connection);
    }
    private boolean defaultBool(Boolean value, boolean fallback) { return value == null ? fallback : value; }
    private int defaultInt(Integer value) { return value == null ? 0 : value; }
    private boolean isSuccess(String status) { return "PUBLISH_COMPLETE".equals(status); }
    private boolean isFailed(String status) { return "FAILED".equals(status); }

    private String resolvePrivacy(String requested, List<String> options) {
        if (options == null || options.isEmpty()) return requested;
        for (String option : options) if (option.equalsIgnoreCase(requested)) return requested;
        for (String option : options) if ("SELF_ONLY".equalsIgnoreCase(option)) return option;
        return options.get(0);
    }

    private boolean isVerifiedPullUrl(String url, String domain) {
        if (!StrUtil.startWithIgnoreCase(url, "https://") || StrUtil.isBlank(domain)) return false;
        try {
            String host = URI.create(url).getHost().toLowerCase(Locale.ROOT);
            String expected = domain.replaceFirst("(?i)^https?://", "");
            int slash = expected.indexOf('/'); if (slash >= 0) expected = expected.substring(0, slash);
            expected = expected.toLowerCase(Locale.ROOT);
            return host.equals(expected) || host.endsWith("." + expected);
        } catch (Exception ex) { return false; }
    }

    private TkOpenTiktokPublishVO.TaskResp toTaskResp(TkOpenTiktokPublishTaskDO task) {
        TkOpenTiktokPublishVO.TaskResp response = new TkOpenTiktokPublishVO.TaskResp();
        response.setTaskId(task.getTaskId());
        response.setMediaType(normalizeMediaType(task.getMediaType()));
        response.setMediaId(task.getMediaId());
        if (isPhoto(task) && taskMediaMapper != null) {
            List<String> mediaIds = taskMediaMapper.selectByClientAndTaskId(task.getClientId(), task.getTaskId())
                    .stream().map(TkOpenTiktokPublishTaskMediaDO::getMediaId).collect(Collectors.toList());
            response.setPhotoMediaIds(mediaIds);
            response.setPhotoCount(mediaIds.size());
            response.setPhotoCoverIndex(task.getPhotoCoverIndex());
            response.setAutoAddMusic(task.getAutoAddMusic());
        }
        response.setExternalRequestId(task.getExternalRequestId());
        response.setStatus(task.getStatus()); response.setAccountCount(task.getAccountCount()); response.setSuccessCount(task.getSuccessCount());
        response.setFailedCount(task.getFailedCount()); response.setPendingCount(task.getPendingCount()); response.setFailReason(task.getFailReason());
        response.setScheduledAt(task.getScheduledAt());
        response.setRegionCode(task.getScheduleRegionCode());
        response.setRegionName(task.getScheduleRegionName());
        response.setScheduleTimezone(task.getScheduleTimezone());
        response.setScheduleUtcTime(task.getScheduleUtcTime());
        response.setScheduleBeijingTime(task.getScheduleBeijingTime());
        response.setScheduleEpochMillis(task.getScheduleUtcTime() == null ? null
                : task.getScheduleUtcTime().toInstant(ZoneOffset.UTC).toEpochMilli());
        response.setScheduleUtcOffset(task.getScheduleUtcOffset());
        response.setScheduleStatus(task.getScheduleStatus());
        boolean mutableSchedule = "SCHEDULED".equals(task.getStatus()) && task.getScheduledAt() != null;
        response.setCanReschedule(mutableSchedule);
        response.setCanCancel(mutableSchedule);
        response.setCreateTime(task.getCreateTime()); response.setUpdateTime(task.getUpdateTime()); return response;
    }

    static LocalDateTime parseScheduledAt(String raw) {
        if (StrUtil.isBlank(raw)) return null;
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
                    throw TkOpenApiException.badRequest("SCHEDULE_TIME_INVALID",
                            "scheduledAt must be an ISO-8601 date-time");
                }
            }
        }
    }

    private void validateSchedule(TkOpenTiktokPublishVO.TaskCreateReq request,
                                  TkOpenTiktokScheduleTimeService.ScheduleTime scheduleTime, int accountCount) {
        if (scheduleTime == null) return;
        if (!scheduleTime.instant().isAfter(Instant.now())) {
            throw TkOpenApiException.badRequest("SCHEDULE_TIME_INVALID", "scheduledAt must be in the future");
        }
        if (accountCount != 1) {
            throw TkOpenApiException.badRequest("SCHEDULE_ACCOUNT_COUNT_INVALID",
                    "scheduled publish supports exactly one TikTok account");
        }
        if (!"DIRECT_POST".equals(request.getPostMode())) {
            throw TkOpenApiException.badRequest("SCHEDULE_MODE_UNSUPPORTED",
                    "scheduled publish supports DIRECT_POST only");
        }
    }

    private void validateOptionalIdempotencyKey(String idempotencyKey) {
        if (StrUtil.isNotBlank(idempotencyKey) && idempotencyKey.length() > 128) {
            throw TkOpenApiException.badRequest("IDEMPOTENCY_KEY_INVALID", "Idempotency-Key is too long");
        }
    }

    private TkOpenTiktokPublishVO.DetailResp toDetailResp(TkOpenTiktokPublishDetailDO detail) {
        TkOpenTiktokPublishVO.DetailResp response = new TkOpenTiktokPublishVO.DetailResp();
        response.setDetailId(detail.getDetailId()); response.setTaskId(detail.getTaskId()); response.setConnectionId(detail.getConnectionId());
        response.setAccountName(detail.getAccountName()); response.setStatus(detail.getStatus()); response.setTiktokStatus(detail.getTiktokStatus());
        response.setPublishId(detail.getPublishId()); response.setPublishUrl(detail.getPublishUrl()); response.setFailReason(detail.getFailReason());
        response.setRetryCount(detail.getRetryCount()); response.setUpdateTime(detail.getUpdateTime()); return response;
    }

    private String metricsStateBeforePublicPost(TkOpenTiktokPublishDetailDO detail) {
        if ("FAILED".equals(detail.getStatus())) return "FAILED";
        if ("SEND_TO_USER_INBOX".equalsIgnoreCase(detail.getTiktokStatus())) return "UNAVAILABLE";
        if ("PENDING".equals(detail.getStatus())) return "WAITING_PUBLISH";
        return StrUtil.blankToDefault(detail.getMetricsStatus(), "WAITING_PUBLIC");
    }

    private TkOpenTiktokPublishVO.MetricsResp batchFailure(String taskId, String status, String reason) {
        TkOpenTiktokPublishVO.MetricsResp response = new TkOpenTiktokPublishVO.MetricsResp();
        response.setTaskId(taskId);
        response.setMetricsStatus(status);
        response.setMetricsFailReason(reason);
        return response;
    }

    private boolean containsInvalidAccessToken(
            Map<String, TkOpenPublishPlatformAdapter.VideoMetricsResult> metrics) {
        return metrics != null && metrics.values().stream().anyMatch(Objects::nonNull)
                && metrics.values().stream().anyMatch(TkOpenPublishPlatformAdapter.VideoMetricsResult::isAccessTokenInvalid);
    }

    private TkOpenTiktokPublishVO.MetricsResp persistMetrics(TkOpenTiktokPublishDetailDO detail,
                                                              TkOpenPublishPlatformAdapter.VideoMetricsResult result) {
        LocalDateTime now = LocalDateTime.now();
        detail.setPublicPostId(StrUtil.blankToDefault(result.getPublicPostId(), detail.getPublicPostId()));
        detail.setPublishUrl(StrUtil.blankToDefault(result.getShareUrl(), detail.getPublishUrl()));
        detail.setViewCount(result.getViewCount());
        detail.setLikeCount(result.getLikeCount());
        detail.setCommentCount(result.getCommentCount());
        detail.setShareCount(result.getShareCount());
        detail.setMetricsStatus("AVAILABLE");
        detail.setMetricsFailReason(null);
        detail.setMetricsLastSyncTime(now);
        detailMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishDetailDO.class)
                .eq(TkOpenTiktokPublishDetailDO::getId, detail.getId())
                .set(TkOpenTiktokPublishDetailDO::getPublicPostId, detail.getPublicPostId())
                .set(TkOpenTiktokPublishDetailDO::getPublishUrl, detail.getPublishUrl())
                .set(TkOpenTiktokPublishDetailDO::getViewCount, detail.getViewCount())
                .set(TkOpenTiktokPublishDetailDO::getLikeCount, detail.getLikeCount())
                .set(TkOpenTiktokPublishDetailDO::getCommentCount, detail.getCommentCount())
                .set(TkOpenTiktokPublishDetailDO::getShareCount, detail.getShareCount())
                .set(TkOpenTiktokPublishDetailDO::getMetricsStatus, detail.getMetricsStatus())
                .set(TkOpenTiktokPublishDetailDO::getMetricsFailReason, (String) null)
                .set(TkOpenTiktokPublishDetailDO::getMetricsLastSyncTime, now));
        TkOpenTiktokPublishVO.MetricsResp response = toMetricsResp(detail, "AVAILABLE", null);
        Long publishedAt = result.getPublishedAtEpochSeconds();
        if (publishedAt != null && publishedAt > 0 && publishedAt <= Instant.now().getEpochSecond()) {
            response.setPublishedAt(Instant.ofEpochSecond(publishedAt).toString());
        }
        return response;
    }

    private TkOpenTiktokPublishVO.MetricsResp persistMetricsFailure(TkOpenTiktokPublishDetailDO detail,
                                                                      String status, String reason) {
        String safeReason = StrUtil.maxLength(StrUtil.blankToDefault(reason, "TikTok video metrics query failed"), 1000);
        detail.setMetricsStatus(status);
        detail.setMetricsFailReason(safeReason);
        detail.setMetricsLastSyncTime(LocalDateTime.now());
        detailMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokPublishDetailDO.class)
                .eq(TkOpenTiktokPublishDetailDO::getId, detail.getId())
                .set(TkOpenTiktokPublishDetailDO::getMetricsStatus, status)
                .set(TkOpenTiktokPublishDetailDO::getMetricsFailReason, safeReason)
                .set(TkOpenTiktokPublishDetailDO::getMetricsLastSyncTime, detail.getMetricsLastSyncTime()));
        return toMetricsResp(detail, status, safeReason);
    }

    private TkOpenTiktokPublishVO.MetricsResp toMetricsResp(TkOpenTiktokPublishDetailDO detail,
                                                              String status, String reason) {
        TkOpenTiktokPublishVO.MetricsResp response = new TkOpenTiktokPublishVO.MetricsResp();
        response.setTaskId(detail.getTaskId());
        response.setDetailId(detail.getDetailId());
        response.setConnectionId(detail.getConnectionId());
        response.setPublishId(detail.getPublishId());
        response.setPublicPostId(detail.getPublicPostId());
        response.setPublishUrl(detail.getPublishUrl());
        response.setMetricsStatus(status);
        response.setViewCount(detail.getViewCount());
        response.setLikeCount(detail.getLikeCount());
        response.setCommentCount(detail.getCommentCount());
        response.setShareCount(detail.getShareCount());
        response.setMetricsLastSyncTime(detail.getMetricsLastSyncTime());
        response.setMetricsFailReason(reason);
        return response;
    }

    @PreDestroy public void destroy() {
        stopping = true;
        executor.shutdown();
        uploadExecutor.shutdown();
        recoveryExecutor.shutdown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
        try {
            for (ExecutorService lane : Arrays.asList(executor, uploadExecutor, recoveryExecutor)) {
                if (!lane.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS))
                    lane.shutdownNow();
            }
        }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        finally {
            executor.shutdownNow();
            uploadExecutor.shutdownNow();
            recoveryExecutor.shutdownNow();
            heartbeats.shutdownNow();
        }
    }

    private static class UploadSource {
        private static final long MAX_SINGLE_CHUNK_SIZE = 64_000_000L;
        private static final long DEFAULT_CHUNK_SIZE = 32_000_000L;
        private static final long MAX_VIDEO_SIZE = TkTiktokMediaTransfer.CONTENT_POSTING_VIDEO_MAX_BYTES;

        private final boolean pullFromUrl; private final Path file; private final boolean temporary;
        private String pullUrl;
        private final long size; private final long chunkSize; private final int totalChunks;
        private UploadSource(boolean pull, Path file, boolean temporary, long size, long chunkSize, int totalChunks) {
            this.pullFromUrl = pull; this.file = file; this.temporary = temporary; this.size = size; this.chunkSize = chunkSize; this.totalChunks = totalChunks;
        }
        static UploadSource pull(String url, long size) {
            UploadSource source = new UploadSource(true, null, false, size, 0, 0);
            source.pullUrl = url;
            return source;
        }
        static UploadSource file(Path path, boolean temporary) throws Exception {
            long size = Files.size(path);
            if (size <= 0 || size > MAX_VIDEO_SIZE) {
                throw new IllegalArgumentException("TikTok upload size must be between 1 byte and 4GB");
            }
            long chunkSize = size <= MAX_SINGLE_CHUNK_SIZE ? size : DEFAULT_CHUNK_SIZE;
            int totalChunks = size <= MAX_SINGLE_CHUNK_SIZE ? 1 : Math.toIntExact(size / DEFAULT_CHUNK_SIZE);
            return new UploadSource(false, path, temporary, size, chunkSize, Math.max(1, totalChunks));
        }
        void cleanup() { if (temporary && file != null) try { Files.deleteIfExists(file); } catch (Exception ignored) {} }
    }
}
