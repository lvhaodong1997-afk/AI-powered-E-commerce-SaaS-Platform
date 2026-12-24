package cn.iocoder.yudao.module.tk.service.tiktok;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.service.config.TkApiKeyConfigService;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;
import java.util.stream.Collectors;

@Component
@Slf4j
public class TkTiktokApiClient {

    public static final String PROVIDER = "TIKTOK";

    private static final String TOKEN_URL = "https://open.tiktokapis.com/v2/oauth/token/";
    private static final String QR_CODE_URL = "https://open.tiktokapis.com/v2/oauth/get_qrcode/";
    private static final String QR_CODE_STATUS_URL = "https://open.tiktokapis.com/v2/oauth/check_qrcode/";
    private static final String USER_INFO_URL = "https://open.tiktokapis.com/v2/user/info/";
    private static final String CREATOR_INFO_URL = "https://open.tiktokapis.com/v2/post/publish/creator_info/query/";
    private static final String DIRECT_POST_URL = "https://open.tiktokapis.com/v2/post/publish/video/init/";
    private static final String INBOX_POST_URL = "https://open.tiktokapis.com/v2/post/publish/inbox/video/init/";
    private static final String PHOTO_POST_URL = "https://open.tiktokapis.com/v2/post/publish/content/init/";
    private static final String STATUS_URL = "https://open.tiktokapis.com/v2/post/publish/status/fetch/";
    private static final String VIDEO_LIST_URL = "https://open.tiktokapis.com/v2/video/list/";
    private static final String VIDEO_QUERY_URL = "https://open.tiktokapis.com/v2/video/query/"
            + "?fields=id,create_time,cover_image_url,share_url,video_description,duration,height,width,title,embed_html,embed_link,like_count,comment_count,share_count,view_count,is_aigc";
    private static final String USER_INFO_FIELDS = "open_id,union_id,avatar_url,display_name,username,bio_description,profile_deep_link,is_verified,follower_count,following_count,likes_count,video_count";
    private static final int UPLOAD_MAX_ATTEMPTS = 3;
    private static final long[] QUERY_RETRY_DELAYS_MILLIS = {5_000L, 15_000L, 30_000L};

    @Resource
    private TkApiKeyConfigService configService;

    private final TkTiktokMediaTransfer mediaTransfer;
    private final String provider;

    public TkTiktokApiClient() {
        this(new TkTiktokMediaTransfer());
    }

    public TkTiktokApiClient(TkTiktokMediaTransfer mediaTransfer) {
        this(mediaTransfer, PROVIDER);
    }

    private TkTiktokApiClient(TkTiktokMediaTransfer mediaTransfer, String provider) {
        this.mediaTransfer = java.util.Objects.requireNonNull(mediaTransfer);
        this.provider = provider;
    }

    public TkTiktokApiClient forChannel(String channel) {
        String selected = TkTiktokChannelService.A.equals(TkTiktokChannelService.stored(channel))
                ? PROVIDER : TkTiktokChannelService.B_PROVIDER;
        if (selected.equals(provider)) {
            return this;
        }
        TkTiktokApiClient client = new TkTiktokApiClient(mediaTransfer, selected);
        client.configService = configService;
        return client;
    }

    public boolean isConfigured() {
        String key = getClientKey();
        String secret = getClientSecret();
        return StrUtil.isAllNotBlank(key, secret) && (PROVIDER.equals(provider)
                || (!key.equals(TkTiktokChannelService.globalConfig(configService, PROVIDER, "client-key"))
                && !secret.equals(TkTiktokChannelService.globalConfig(configService, PROVIDER, "client-secret"))));
    }

    private String config(String key) {
        return PROVIDER.equals(provider) ? configService.getValue(provider, key)
                : TkTiktokChannelService.globalConfig(configService, provider, key);
    }

    public String getClientKey() {
        return config("client-key");
    }

    public String getClientSecret() {
        return config("client-secret");
    }

    public String getRedirectUri() {
        return config("redirect-uri");
    }

    public String getDefaultScopes() {
        String defaultScopes = "user.info.basic,user.info.profile,user.info.stats,video.publish,video.upload,video.list";
        return PROVIDER.equals(provider) ? configService.getValueOrDefault(provider, "default-scopes", defaultScopes)
                : StrUtil.blankToDefault(config("default-scopes"), defaultScopes);
    }

    public String getDefaultPostMode() {
        return PROVIDER.equals(provider) ? configService.getValueOrDefault(provider, "default-post-mode", "DIRECT_POST")
                : StrUtil.blankToDefault(config("default-post-mode"), "DIRECT_POST");
    }

    public String getVerifiedPullDomain() {
        return config("verified-pull-domain");
    }

    public JsonNode exchangeCode(String code, String redirectUri, String codeVerifier) {
        Map<String, Object> form = new HashMap<>();
        form.put("client_key", getClientKey());
        form.put("client_secret", getClientSecret());
        form.put("code", code);
        form.put("grant_type", "authorization_code");
        if (StrUtil.isNotBlank(redirectUri)) {
            form.put("redirect_uri", redirectUri);
        }
        if (StrUtil.isNotBlank(codeVerifier)) {
            form.put("code_verifier", codeVerifier);
        }
        log.info("[exchangeCode][redirectUri({}) codeLength({}) codeVerifier({})]", redirectUri,
                StrUtil.length(code), StrUtil.isNotBlank(codeVerifier));
        return postForm(TOKEN_URL, form);
    }

    public TokenRefreshResult refreshAccessToken(String refreshToken) {
        if (StrUtil.isBlank(refreshToken)) {
            return TokenRefreshResult.failure("refresh_token_missing", "账号缺少 Refresh Token");
        }
        Map<String, Object> form = new HashMap<>();
        form.put("client_key", getClientKey());
        form.put("client_secret", getClientSecret());
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", refreshToken);
        return parseTokenRefresh(postForm(TOKEN_URL, form));
    }

    static TokenRefreshResult parseTokenRefresh(JsonNode root) {
        String errorCode = root.path("error").isTextual()
                ? root.path("error").asText(null) : getErrorNode(root).path("code").asText(null);
        if (StrUtil.isNotBlank(errorCode) && !"ok".equals(errorCode)) {
            String message = StrUtil.blankToDefault(root.path("error_description").asText(null),
                    getErrorNode(root).path("message").asText(null));
            String logId = StrUtil.blankToDefault(root.path("log_id").asText(null),
                    getErrorNode(root).path("log_id").asText(null));
            return TokenRefreshResult.failure(errorCode, formatApiError(errorCode, message,
                    "TikTok Token 刷新失败", logId));
        }
        JsonNode data = root.hasNonNull("access_token") ? root : root.path("data");
        String accessToken = data.path("access_token").asText(null);
        if (StrUtil.isBlank(accessToken)) {
            return TokenRefreshResult.failure("invalid_response", "TikTok Token 刷新响应缺少 Access Token");
        }
        return new TokenRefreshResult(true, accessToken, data.path("refresh_token").asText(null),
                data.path("expires_in").asLong(0L), data.path("refresh_expires_in").asLong(0L),
                data.path("scope").asText(null), data.path("open_id").asText(null), null, null);
    }

    public JsonNode createQrCode(String state) {
        return createQrCode(state, getDefaultScopes());
    }

    JsonNode createQrCode(String state, String scopes) {
        Map<String, Object> form = new HashMap<>();
        form.put("client_key", getClientKey());
        form.put("scope", scopes);
        form.put("state", state);
        return postForm(QR_CODE_URL, form);
    }

    public JsonNode checkQrCode(String qrcodeToken) {
        Map<String, Object> form = new HashMap<>();
        form.put("client_key", getClientKey());
        form.put("client_secret", getClientSecret());
        form.put("token", qrcodeToken);
        return postForm(QR_CODE_STATUS_URL, form);
    }

    public CreatorInfo queryCreatorInfo(String accessToken) {
        if (StrUtil.isBlank(accessToken)) {
            return new CreatorInfo(false, "账号缺少 Access Token", new ArrayList<>(),
                    false, false, false, null, null);
        }
        return parseCreatorInfo(executeQueryWithRetry("creator_info",
                () -> postJson(CREATOR_INFO_URL, accessToken, new HashMap<>(), "creator_info")));
    }

    static CreatorInfo parseCreatorInfo(JsonNode root) {
        JsonNode error = getErrorNode(root);
        if (!"ok".equals(error.path("code").asText())) {
            return new CreatorInfo(false, formatApiError(error, "TikTok creator_info 查询失败"),
                    new ArrayList<>(), false, false, false, null, error.path("code").asText(null));
        }
        JsonNode data = root.path("data");
        List<String> privacyLevelOptions = new ArrayList<>();
        data.path("privacy_level_options").forEach(option -> {
            if (StrUtil.isNotBlank(option.asText())) {
                privacyLevelOptions.add(option.asText().trim());
            }
        });
        Integer maxDuration = data.path("max_video_post_duration_sec").isNumber()
                ? data.path("max_video_post_duration_sec").asInt() : null;
        return new CreatorInfo(true, null, privacyLevelOptions,
                data.path("comment_disabled").asBoolean(false),
                data.path("duet_disabled").asBoolean(false),
                data.path("stitch_disabled").asBoolean(false),
                maxDuration, null);
    }

    UserInfo queryBasicIdentity(String accessToken) {
        return parseUserInfo(getJson(USER_INFO_URL + "?fields=open_id,display_name", accessToken, "user_info"));
    }

    public UserInfo queryUserInfo(String accessToken) {
        if (StrUtil.isBlank(accessToken)) {
            return new UserInfo(false, "账号缺少 Access Token", null, null, null, null, null,
                    null, null, null, null);
        }
        try {
            JsonNode root = executeQueryWithRetry("user_info",
                    () -> getJson(USER_INFO_URL + "?fields=" + userInfoFields(), accessToken, "user_info"));
            return parseUserInfo(root);
        } catch (Exception ex) {
            return new UserInfo(false, "TikTok user_info 查询失败：" + ex.getMessage(),
                    null, null, null, null, null, null, null, null, null);
        }
    }

    static UserInfo parseUserInfo(JsonNode root) {
        JsonNode error = getErrorNode(root);
        if (!"ok".equals(error.path("code").asText())) {
            return new UserInfo(false, formatApiError(error, "TikTok user_info 查询失败"),
                    error.path("code").asText(null), null, null, null, null, null, null, null,
                    null, null, null, null, null);
        }
        JsonNode user = root.path("data").path("user");
        return new UserInfo(true, null, null,
                user.path("open_id").asText(null),
                user.path("union_id").asText(null),
                user.path("display_name").asText(null),
                user.path("username").asText(null),
                user.path("avatar_url").asText(null),
                user.path("bio_description").asText(null),
                user.path("profile_deep_link").asText(null),
                user.has("is_verified") && !user.path("is_verified").isNull()
                        ? user.path("is_verified").asBoolean() : null,
                numberAsLong(user.path("follower_count")),
                numberAsLong(user.path("following_count")),
                numberAsLong(user.path("likes_count")),
                numberAsLong(user.path("video_count")));
    }

    public PublishResult initPhotoPost(String accessToken, Map<String, Object> payload) {
        if (StrUtil.isBlank(accessToken)) {
            return new PublishResult(false, null, null, "账号缺少 Access Token", null);
        }
        return parsePublishResult(postJson(PHOTO_POST_URL, accessToken, payload, "photo_publish_init"));
    }

    public static Map<String, Object> buildPhotoPostPayload(String title, String caption, List<String> photoUrls, int coverIndex) {
        if (photoUrls == null || photoUrls.isEmpty() || photoUrls.size() > 35
                || coverIndex < 0 || coverIndex >= photoUrls.size()) {
            throw new IllegalArgumentException("图文需要 1-35 张图片，封面必须在图片列表中");
        }
        if ((title != null && title.length() > 90) || (caption != null && caption.length() > 4000)) {
            throw new IllegalArgumentException("图文标题最多 90 字，描述最多 4000 字（按 UTF-16 计数）");
        }
        for (String url : photoUrls) {
            if (StrUtil.isBlank(url) || !url.startsWith("https://")) {
                throw new IllegalArgumentException("图文图片必须使用 HTTPS 地址");
            }
        }
        Map<String, Object> postInfo = new HashMap<>();
        postInfo.put("title", StrUtil.blankToDefault(title, "TikTok 图文发布"));
        postInfo.put("description", StrUtil.nullToEmpty(caption));
        Map<String, Object> sourceInfo = new HashMap<>();
        sourceInfo.put("source", "PULL_FROM_URL");
        sourceInfo.put("photo_images", photoUrls);
        sourceInfo.put("photo_cover_index", coverIndex);
        Map<String, Object> payload = new HashMap<>();
        payload.put("media_type", "PHOTO");
        payload.put("post_mode", "DIRECT_POST");
        payload.put("post_info", postInfo);
        payload.put("source_info", sourceInfo);
        return payload;
    }

    public PublishResult initVideoPost(String accessToken, String postMode, Map<String, Object> payload) {
        if (StrUtil.isBlank(accessToken)) {
            return new PublishResult(false, null, null, "账号缺少 Access Token", null);
        }
        return parsePublishResult(postJson("UPLOAD_TO_INBOX".equals(postMode) ? INBOX_POST_URL : DIRECT_POST_URL,
                accessToken, payload, "publish_init"));
    }

    static PublishResult parsePublishResult(JsonNode root) {
        JsonNode error = getErrorNode(root);
        if (!"ok".equals(error.path("code").asText())) {
            return new PublishResult(false, null, null, formatApiError(error, "TikTok 初始化发布失败"),
                    error.path("code").asText(null));
        }
        JsonNode data = root.path("data");
        return new PublishResult(true, data.path("publish_id").asText(null),
                data.path("upload_url").asText(null), null, null);
    }

    public void uploadVideoChunks(String uploadUrl, byte[] videoBytes, int chunkSize, int totalChunkCount) {
        long deadline = mediaTransfer.newUploadDeadline();
        int total = videoBytes.length;
        int offset = 0;
        for (int chunkIndex = 0; chunkIndex < totalChunkCount; chunkIndex++) {
            int end = chunkIndex == totalChunkCount - 1 ? total - 1 : offset + chunkSize - 1;
            byte[] chunk = java.util.Arrays.copyOfRange(videoBytes, offset, end + 1);
            uploadChunkWithRetry(uploadUrl, chunk, "video/mp4", offset, total, chunkIndex, totalChunkCount,
                    () -> { }, deadline);
            offset = end + 1;
        }
    }

    public void uploadVideoChunks(String uploadUrl, Path videoFile, String contentType) {
        resumeUploadVideoChunks(uploadUrl, videoFile, contentType, 0L);
    }

    /**
     * Continues the existing upload using the original planner layout, without initializing a new post.
     * TikTok uploaded_bytes is a count (1-indexed), so it is already the next zero-based byte offset.
     * The caller must supply the same file and upload URL used for initialization.
     */
    public void resumeUploadVideoChunks(String uploadUrl, Path videoFile, String contentType, long uploadedBytes) {
        resumeUploadVideoChunks(uploadUrl, videoFile, contentType, uploadedBytes, () -> { });
    }

    /** Checks upload ownership before every HTTP attempt, including retries; hook failures propagate unchanged. */
    public void resumeUploadVideoChunks(String uploadUrl, Path videoFile, String contentType, long uploadedBytes,
                                       Runnable beforeChunk) {
        resumeUploadVideoChunks(uploadUrl, videoFile, contentType, uploadedBytes, beforeChunk, null);
    }

    public void resumeUploadVideoChunks(String uploadUrl, Path videoFile, String contentType, long uploadedBytes,
                                        Runnable beforeChunk, LongFunction<Long> queryUploadedBytes) {
        if (videoFile == null || !Files.isRegularFile(videoFile)) {
            throw new IllegalArgumentException("TikTok 上传文件不存在");
        }
        String mimeType = normalizeVideoMimeType(contentType);
        long deadline = mediaTransfer.newUploadDeadline();
        try {
            long total = Files.size(videoFile);
            TkTiktokUploadPlanner.UploadPlan plan = TkTiktokUploadPlanner.plan(total);
            if (uploadedBytes < 0 || uploadedBytes > total) {
                throw new IllegalArgumentException("TikTok 已上传字节数超出文件范围");
            }
            if (uploadedBytes == total) {
                return;
            }
            int firstChunk = uploadChunkIndex(plan, uploadedBytes);
            try (SeekableByteChannel channel = Files.newByteChannel(videoFile);
                 InputStream inputStream = Channels.newInputStream(channel)) {
                channel.position(uploadedBytes);
                for (int chunkIndex = firstChunk; chunkIndex < plan.getTotalChunkCount();) {
                    mediaTransfer.checkUploadActive(deadline);
                    int length = Math.toIntExact(plan.chunkLength(chunkIndex));
                    byte[] chunk = readChunk(inputStream, length, deadline);
                    long confirmedBytes = uploadChunkWithRetry(uploadUrl, chunk, mimeType, plan.chunkOffset(chunkIndex), total,
                            chunkIndex, plan.getTotalChunkCount(), beforeChunk, deadline, queryUploadedBytes);
                    chunkIndex = uploadChunkIndex(plan, confirmedBytes);
                    channel.position(confirmedBytes);
                }
            }
        } catch (TkTiktokMediaTransfer.TransferStoppedException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        } catch (IOException ex) {
            throw new IllegalStateException("读取 TikTok 上传文件失败：" + ex.getMessage(), ex);
        }
    }

    private int uploadChunkIndex(TkTiktokUploadPlanner.UploadPlan plan, long uploadedBytes) {
        if (uploadedBytes == plan.getVideoSize()) return plan.getTotalChunkCount();
        for (int index = 0; index < plan.getTotalChunkCount(); index++) {
            if (plan.chunkOffset(index) == uploadedBytes) return index;
        }
        throw new IllegalArgumentException("TikTok 已上传字节数不在原始分片边界");
    }

    private byte[] readChunk(InputStream inputStream, int length, long deadline) throws IOException {
        byte[] chunk = new byte[length];
        int offset = 0;
        while (offset < length) {
            mediaTransfer.checkUploadActive(deadline);
            int read = inputStream.read(chunk, offset, length - offset);
            if (read < 0) {
                throw new EOFException("上传文件在分片读取过程中提前结束");
            }
            offset += read;
        }
        return chunk;
    }

    private void uploadChunkWithRetry(String uploadUrl, byte[] chunk, String contentType,
                                      long offset, long total, int chunkIndex, int totalChunkCount,
                                      Runnable beforeChunk, long deadline) {
        uploadChunkWithRetry(uploadUrl, chunk, contentType, offset, total, chunkIndex, totalChunkCount,
                beforeChunk, deadline, null);
    }

    private long uploadChunkWithRetry(String uploadUrl, byte[] chunk, String contentType,
                                      long offset, long total, int chunkIndex, int totalChunkCount,
                                      Runnable beforeChunk, long deadline, LongFunction<Long> queryUploadedBytes) {
        Exception lastFailure = null;
        long end = offset + chunk.length - 1;
        for (int attempt = 0; attempt < UPLOAD_MAX_ATTEMPTS; attempt++) {
            boolean uncertainProgress = false;
            checkUploadActive(deadline);
            // A fenced worker must stop; never catch a lease failure as a retryable transport error.
            beforeChunk.run();
            try {
                int status = mediaTransfer.putChunk(uploadUrl, chunk, normalizeVideoMimeType(contentType),
                        offset, total, deadline);
                if (isSuccessfulUploadStatus(status)) {
                    return end + 1;
                }
                UploadException error = new UploadException(status);
                if (status != 416 && !isRetryableUploadStatus(status)) {
                    throw error;
                }
                lastFailure = error;
                uncertainProgress = true;
            } catch (UploadException ex) {
                throw ex;
            } catch (TkTiktokMediaTransfer.TransferStoppedException ex) {
                throw new IllegalStateException(ex.getMessage(), ex);
            } catch (Exception ex) {
                lastFailure = ex;
                uncertainProgress = true;
            }
            if (uncertainProgress) {
                // An unacknowledged PUT may already be accepted. Never replay it based on a local offset alone.
                checkUploadActive(deadline);
                log.warn("[uploadProgress][offset({}) end({}) total({}) attempt({}) reason({})]",
                        offset, end, total, attempt + 1, safeExceptionMessage(lastFailure));
                if (queryUploadedBytes == null) {
                    throw new IllegalStateException("TikTok upload progress is uncertain; reconcile before retry", lastFailure);
                }
                Long confirmedBytes = queryUploadedBytes.apply(deadline);
                checkUploadActive(deadline);
                if (confirmedBytes == null || confirmedBytes < offset || confirmedBytes > total) {
                    throw new IllegalStateException("TikTok returned missing or inconsistent upload progress", lastFailure);
                }
                try {
                    uploadChunkIndex(TkTiktokUploadPlanner.plan(total), confirmedBytes);
                } catch (IllegalArgumentException invalidBoundary) {
                    throw new IllegalStateException("TikTok upload progress is outside the original chunk boundaries", invalidBoundary);
                }
                log.info("[uploadProgress][offset({}) confirmedBytes({}) total({})]", offset, confirmedBytes, total);
                if (confirmedBytes > offset) return confirmedBytes;
            }
            if (attempt + 1 < UPLOAD_MAX_ATTEMPTS) {
                checkUploadActive(deadline);
                sleepBeforeUploadRetry(attempt, deadline);
            }
        }
        throw new IllegalStateException(StrUtil.format(
                "TikTok 分片上传重试失败，分片 {}/{}，范围 bytes {}-{}",
                chunkIndex + 1, totalChunkCount, offset, end), lastFailure);
    }

    private void checkUploadActive(long deadline) {
        try {
            mediaTransfer.checkUploadActive(deadline);
        } catch (TkTiktokMediaTransfer.TransferStoppedException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    private void sleepBeforeUploadRetry(int attempt, long deadline) {
        try {
            long remainingMillis = Math.max(1L, java.util.concurrent.TimeUnit.NANOSECONDS
                    .toMillis(deadline - System.nanoTime()));
            Thread.sleep(Math.min(100L << attempt, remainingMillis));
            checkUploadActive(deadline);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("TikTok 分片上传重试被中断", ex);
        }
    }

    private boolean isRetryableUploadStatus(int status) {
        return status >= 500 && status <= 599;
    }

    private String normalizeVideoMimeType(String contentType) {
        String mimeType = StrUtil.blankToDefault(contentType, "video/mp4").toLowerCase();
        if (!"video/mp4".equals(mimeType)
                && !"video/quicktime".equals(mimeType)
                && !"video/webm".equals(mimeType)) {
            throw new IllegalArgumentException("TikTok 不支持的视频 MIME 类型：" + contentType);
        }
        return mimeType;
    }

    public static class UploadException extends IllegalStateException {

        private final int status;

        public UploadException(int status) {
            super("TikTok 分片上传失败，HTTP " + status);
            this.status = status;
        }

        public int getStatus() {
            return status;
        }

        public boolean isUploadUrlExpired() {
            return status == 403;
        }

        public boolean isRecoverable() {
            return status == 403 || status == 404 || status == 416 || isRetryableStatus(status);
        }

        private boolean isRetryableStatus(int status) {
            return status >= 500 && status <= 599;
        }
    }

    public PostStatusResult fetchPostStatus(String accessToken, String publishId) {
        if (StrUtil.isBlank(accessToken) || StrUtil.isBlank(publishId)) {
            return new PostStatusResult(false, "FAILED", "账号缺少 Access Token 或发布编号", null);
        }
        Map<String, Object> payload = new HashMap<>();
        payload.put("publish_id", publishId);
        return parsePostStatusResult(executeQueryWithRetry("publish_status",
                () -> postJson(STATUS_URL, accessToken, payload, "publish_status")));
    }

    /** Exactly one transport request; durable polling owns retry timing and per-request budget. */
    public PostStatusResult fetchPostStatusOnce(String accessToken, String publishId) {
        if (StrUtil.isBlank(accessToken) || StrUtil.isBlank(publishId)) {
            return new PostStatusResult(false, "FAILED", "账号缺少 Access Token 或发布编号", null);
        }
        return parsePostStatusResult(postJson(STATUS_URL, accessToken,
                Collections.singletonMap("publish_id", publishId), "publish_status"));
    }

    /** One bounded query inside an upload; durable recovery handles unavailable progress. */
    public PostStatusResult fetchPostStatus(String accessToken, String publishId, long deadlineNanos) {
        checkUploadActive(deadlineNanos);
        if (StrUtil.isBlank(accessToken) || StrUtil.isBlank(publishId)) {
            throw new IllegalArgumentException("TikTok upload progress requires access token and publish ID");
        }
        Map<String, Object> payload = Collections.singletonMap("publish_id", publishId);
        try {
            TkTiktokMediaTransfer.ApiResponse response = mediaTransfer.post(STATUS_URL, "Bearer " + accessToken,
                    "application/json; charset=UTF-8", JsonUtils.toJsonString(payload), deadlineNanos);
            checkUploadActive(deadlineNanos);
            return parsePostStatusResult(parseJsonResponse(response.status, response.contentType, response.body));
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("TikTok upload progress query failed", ex);
        }
    }

    public VideoQueryResult queryVideoShareUrl(String accessToken, List<String> videoIds) {
        if (StrUtil.isBlank(accessToken) || videoIds == null || videoIds.stream().noneMatch(StrUtil::isNotBlank)) {
            return new VideoQueryResult(false, null, "账号缺少 Access Token 或公开视频编号", null);
        }
        Map<String, Object> filters = new HashMap<>();
        filters.put("video_ids", videoIds);
        Map<String, Object> payload = new HashMap<>();
        payload.put("filters", filters);
        return parseVideoQueryResult(executeQueryWithRetry("video_query",
                () -> postJson(VIDEO_QUERY_URL, accessToken, payload, "video_query")));
    }

    static PostStatusResult parsePostStatusResult(JsonNode root) {
        JsonNode error = getErrorNode(root);
        if (!"ok".equals(error.path("code").asText())) {
            return new PostStatusResult(false, "FAILED", formatApiError(error, "TikTok 状态查询失败"),
                    error.path("code").asText(null), Collections.emptyList());
        }
        JsonNode data = root.path("data");
        JsonNode uploadedBytes = data.path("uploaded_bytes");
        JsonNode downloadedBytes = data.path("downloaded_bytes");
        return new PostStatusResult(true, data.path("status").asText("PROCESSING"),
                data.path("fail_reason").asText(null), null,
                parsePublicPostIds(data.path("publicaly_available_post_id")),
                uploadedBytes.isIntegralNumber() && uploadedBytes.canConvertToLong() ? uploadedBytes.longValue() : null,
                downloadedBytes.isIntegralNumber() && downloadedBytes.canConvertToLong() && downloadedBytes.longValue() >= 0
                        ? downloadedBytes.longValue() : null);
    }

    static VideoQueryResult parseVideoQueryResult(JsonNode root) {
        JsonNode error = getErrorNode(root);
        if (!"ok".equals(error.path("code").asText())) {
            return new VideoQueryResult(false, null, null,
                    formatApiError(error, "TikTok 视频详情查询失败"), error.path("code").asText(null),
                    Collections.emptyList());
        }
        List<VideoInfo> videos = new ArrayList<>();
        for (JsonNode video : root.path("data").path("videos")) {
            videos.add(parseVideoInfo(video));
        }
        VideoInfo first = videos.isEmpty() ? null : videos.get(0);
        return new VideoQueryResult(true, first == null ? null : first.getShareUrl(),
                first == null ? null : first.getEmbedLink(), null, null, videos);
    }

    public VideoListResult listVideos(String accessToken, Long cursor, Integer maxCount) {
        if (StrUtil.isBlank(accessToken)) {
            return new VideoListResult(false, Collections.emptyList(), null, false,
                    "账号缺少 Access Token", null);
        }
        Map<String, Object> payload = new HashMap<>();
        if (cursor != null && cursor > 0) {
            payload.put("cursor", cursor);
        }
        payload.put("max_count", maxCount == null ? 20 : Math.min(Math.max(maxCount, 1), 20));
        String url = VIDEO_LIST_URL + "?fields=id,create_time,cover_image_url,share_url,video_description,duration,height,width,title,embed_html,embed_link,like_count,comment_count,share_count,view_count";
        return parseVideoListResult(executeQueryWithRetry("video_list",
                () -> postJson(url, accessToken, payload, "video_list")));
    }

    static VideoListResult parseVideoListResult(JsonNode root) {
        JsonNode error = getErrorNode(root);
        if (!"ok".equals(error.path("code").asText())) {
            return new VideoListResult(false, Collections.emptyList(), null, false,
                    formatApiError(error, "TikTok 视频列表查询失败"), error.path("code").asText(null));
        }
        JsonNode data = root.path("data");
        List<VideoInfo> videos = new ArrayList<>();
        for (JsonNode video : data.path("videos")) {
            videos.add(parseVideoInfo(video));
        }
        Long cursor = data.path("cursor").isIntegralNumber() ? data.path("cursor").asLong() : null;
        return new VideoListResult(true, videos, cursor, data.path("has_more").asBoolean(false), null, null);
    }

    static VideoInfo parseVideoInfo(JsonNode video) {
        return new VideoInfo(
                video.path("id").asText(null),
                numberAsLong(video.path("create_time")),
                video.path("cover_image_url").asText(null),
                video.path("share_url").asText(null),
                video.path("video_description").asText(null),
                numberAsInt(video.path("duration")),
                numberAsInt(video.path("height")),
                numberAsInt(video.path("width")),
                video.path("title").asText(null),
                video.path("embed_html").asText(null),
                video.path("embed_link").asText(null),
                numberAsLong(video.path("like_count")),
                numberAsLong(video.path("comment_count")),
                numberAsLong(video.path("share_count")),
                numberAsLong(video.path("view_count")),
                video.has("is_aigc") && !video.path("is_aigc").isNull()
                        ? video.path("is_aigc").asBoolean() : null);
    }

    private static Long numberAsLong(JsonNode node) {
        return node != null && node.isNumber() ? node.asLong() : null;
    }

    private static Integer numberAsInt(JsonNode node) {
        return node != null && node.isNumber() ? node.asInt() : null;
    }

    private static List<String> parsePublicPostIds(JsonNode idsNode) {
        List<String> ids = new ArrayList<>();
        if (idsNode.isArray()) {
            idsNode.forEach(idNode -> addPostId(ids, idNode));
        } else {
            addPostId(ids, idsNode);
        }
        return ids;
    }

    private static void addPostId(List<String> ids, JsonNode idNode) {
        if (idNode.isIntegralNumber() || idNode.isTextual()) {
            String id = StrUtil.trim(idNode.asText());
            if (StrUtil.isNotBlank(id)) {
                ids.add(id);
            }
        }
    }

    private JsonNode postForm(String url, Map<String, Object> form) {
        String body = form.entrySet().stream()
                .map(entry -> encodeForm(entry.getKey()) + "=" + encodeForm(String.valueOf(entry.getValue())))
                .collect(Collectors.joining("&"));
        try {
            TkTiktokMediaTransfer.ApiResponse response = mediaTransfer.post(url, null,
                    "application/x-www-form-urlencoded", body);
            return parseJsonResponse(response.status, response.contentType, response.body);
        } catch (TikTokApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new TikTokApiException(0, null, false, "request failed: " + safeExceptionMessage(ex), ex);
        }
    }

    private String encodeForm(String value) {
        try {
            return URLEncoder.encode(StrUtil.blankToDefault(value, ""), StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException ex) {
            throw new IllegalStateException("UTF-8 unavailable", ex);
        }
    }

    private JsonNode postJson(String url, String accessToken, Map<String, Object> payload) {
        return postJson(url, accessToken, payload, "api_request");
    }

    private JsonNode postJson(String url, String accessToken, Map<String, Object> payload, String operation) {
        try {
            TkTiktokMediaTransfer.ApiResponse response = mediaTransfer.post(url, "Bearer " + accessToken,
                    "application/json; charset=UTF-8", JsonUtils.toJsonString(payload));
            return parseJsonResponse(response.status, response.contentType, response.body);
        } catch (TikTokApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new TikTokApiException(0, null, !Thread.currentThread().isInterrupted(),
                    operation + " request failed: " + safeExceptionMessage(ex), ex);
        }
    }

    private JsonNode getJson(String url, String accessToken) {
        return getJson(url, accessToken, "api_request");
    }

    private JsonNode getJson(String url, String accessToken, String operation) {
        try {
            TkTiktokMediaTransfer.ApiResponse response = mediaTransfer.get(url, "Bearer " + accessToken);
            return parseJsonResponse(response.status, response.contentType, response.body);
        } catch (TikTokApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new TikTokApiException(0, null, !Thread.currentThread().isInterrupted(),
                    operation + " request failed: " + safeExceptionMessage(ex), ex);
        }
    }

    @FunctionalInterface
    interface JsonRequest {
        JsonNode execute();
    }

    static JsonNode executeQueryWithRetry(String operation, JsonRequest request) {
        return executeQueryWithRetry(operation, request, QUERY_RETRY_DELAYS_MILLIS);
    }

    static JsonNode executeQueryWithRetry(String operation, JsonRequest request, long[] retryDelaysMillis) {
        int maxAttempts = retryDelaysMillis.length + 1;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new TikTokApiException(0, null, false, "query interrupted");
            }
            try {
                return request.execute();
            } catch (TikTokApiException ex) {
                if (!ex.isRetryable() || attempt + 1 >= maxAttempts) {
                    throw ex;
                }
                log.warn("[queryRetry][operation({}) attempt({}/{}) status({}) reason({})]",
                        operation, attempt + 1, maxAttempts, ex.getStatus(), ex.getSafeDetail());
                sleepBeforeQueryRetry(retryDelaysMillis[attempt]);
            }
        }
        throw new IllegalStateException("TikTok query retry loop exited unexpectedly");
    }

    private static void sleepBeforeQueryRetry(long delayMillis) {
        if (delayMillis <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TikTokApiException(0, null, false, "query retry interrupted", ex);
        }
    }

    static JsonNode parseJsonResponse(int status, String contentType, String body) {
        String trimmedBody = StrUtil.trim(body);
        boolean retryable = isRetryableStatus(status);
        if (StrUtil.isBlank(trimmedBody)) {
            throw new TikTokApiException(status, contentType, retryable, "empty response body");
        }
        if (!isJsonContentType(contentType) && !(StrUtil.isBlank(contentType) && looksLikeJson(trimmedBody))) {
            throw new TikTokApiException(status, contentType, retryable,
                    "non-JSON response: " + responseSummary(trimmedBody));
        }
        try {
            JsonNode root = JsonUtils.parseTree(trimmedBody);
            if (root == null || root.isMissingNode() || root.isNull()) {
                throw new IllegalArgumentException("JSON response is empty");
            }
            if (retryable) {
                throw new TikTokApiException(status, contentType, true,
                        "retryable HTTP status response: " + responseSummary(trimmedBody));
            }
            return root;
        } catch (TikTokApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new TikTokApiException(status, contentType, retryable,
                    "invalid JSON response: " + responseSummary(trimmedBody), ex);
        }
    }

    private static boolean isJsonContentType(String contentType) {
        return StrUtil.isNotBlank(contentType) && contentType.toLowerCase().contains("json");
    }

    private static boolean looksLikeJson(String body) {
        return body.startsWith("{") || body.startsWith("[");
    }

    private static boolean isRetryableStatus(int status) {
        return status == 408 || status == 425 || status == 429 || (status >= 500 && status <= 599);
    }

    private static String responseSummary(String body) {
        String summary = body.replaceAll("\\s+", " ").replaceAll("https?://\\S+", "[URL]");
        return StrUtil.maxLength(summary, 256);
    }

    private static String safeExceptionMessage(Exception ex) {
        return StrUtil.maxLength(StrUtil.blankToDefault(ex.getMessage(), ex.getClass().getSimpleName())
                .replaceAll("https?://\\S+", "[URL]"), 256);
    }

    private boolean isSuccessfulUploadStatus(int status) {
        return status == 201 || status == 206;
    }

    private static JsonNode getErrorNode(JsonNode root) {
        JsonNode error = root.path("error");
        if (StrUtil.isBlank(error.path("code").asText(null))) {
            JsonNode dataError = root.path("data").path("error");
            if (StrUtil.isNotBlank(dataError.path("code").asText(null))) {
                return dataError;
            }
        }
        return error;
    }

    private static String formatApiError(JsonNode error, String fallback) {
        String code = error.path("code").asText("");
        String message = StrUtil.blankToDefault(error.path("message").asText(), fallback);
        String logId = StrUtil.blankToDefault(error.path("log_id").asText(), error.path("logid").asText());
        return formatApiError(code, message, fallback, logId);
    }

    private static String formatApiError(String code, String message, String fallback, String logId) {
        message = StrUtil.blankToDefault(message, fallback);
        String reason = StrUtil.isBlank(code) || "ok".equals(code) ? message : code + "：" + message;
        return StrUtil.isBlank(logId) ? reason : reason + "，log_id=" + logId;
    }

    private static boolean isAccessTokenInvalid(String errorCode) {
        return "access_token_invalid".equals(errorCode);
    }

    public static class TikTokApiException extends IllegalStateException {
        private final int status;
        private final String contentType;
        private final boolean retryable;
        private final String safeDetail;

        public TikTokApiException(int status, String contentType, boolean retryable, String detail) {
            this(status, contentType, retryable, detail, null);
        }

        public TikTokApiException(int status, String contentType, boolean retryable,
                                  String detail, Throwable cause) {
            super(StrUtil.format("TikTok upstream response error: HTTP {}, Content-Type {}, {}",
                    status, StrUtil.blankToDefault(contentType, "unknown"), detail), cause);
            this.status = status;
            this.contentType = contentType;
            this.retryable = retryable;
            this.safeDetail = StrUtil.maxLength(StrUtil.blankToDefault(detail, "unknown"), 256);
        }

        public int getStatus() {
            return status;
        }

        public String getContentType() {
            return contentType;
        }

        public boolean isRetryable() {
            return retryable;
        }

        public String getSafeDetail() {
            return safeDetail;
        }
    }

    @Data
    @AllArgsConstructor
    public static class CreatorInfo {
        private boolean success;
        private String failReason;
        private List<String> privacyLevelOptions;
        private boolean commentDisabled;
        private boolean duetDisabled;
        private boolean stitchDisabled;
        private Integer maxVideoPostDurationSec;
        private String errorCode;

        public boolean isAccessTokenInvalid() {
            return TkTiktokApiClient.isAccessTokenInvalid(errorCode);
        }
    }

    @Data
    public static class UserInfo {
        private boolean success;
        private String failReason;
        private String errorCode;
        private String openId;
        private String unionId;
        private String displayName;
        private String username;
        private String avatarUrl;
        private String bioDescription;
        private String profileDeepLink;
        private Boolean verified;
        private Long followerCount;
        private Long followingCount;
        private Long likesCount;
        private Long videoCount;

        public UserInfo(boolean success, String failReason, String openId, String unionId,
                        String displayName, String username, String avatarUrl) {
            this(success, failReason, null, openId, unionId, displayName, username, avatarUrl,
                    null, null, null, null, null, null, null);
        }

        public UserInfo(boolean success, String failReason, String openId, String unionId,
                        String displayName, String username, String avatarUrl,
                        Long followerCount, Long followingCount, Long likesCount, Long videoCount) {
            this(success, failReason, null, openId, unionId, displayName, username, avatarUrl,
                    null, null, null, followerCount, followingCount, likesCount, videoCount);
        }

        public UserInfo(boolean success, String failReason, String errorCode, String openId, String unionId,
                        String displayName, String username, String avatarUrl, String bioDescription,
                        String profileDeepLink, Boolean verified, Long followerCount, Long followingCount,
                        Long likesCount, Long videoCount) {
            this.success = success;
            this.failReason = failReason;
            this.errorCode = errorCode;
            this.openId = openId;
            this.unionId = unionId;
            this.displayName = displayName;
            this.username = username;
            this.avatarUrl = avatarUrl;
            this.bioDescription = bioDescription;
            this.profileDeepLink = profileDeepLink;
            this.verified = verified;
            this.followerCount = followerCount;
            this.followingCount = followingCount;
            this.likesCount = likesCount;
            this.videoCount = videoCount;
        }
    }

    static String userInfoFields() {
        return USER_INFO_FIELDS;
    }

    @Data
    @AllArgsConstructor
    public static class PublishResult {
        private boolean success;
        private String publishId;
        private String uploadUrl;
        private String failReason;
        private String errorCode;

        public boolean isAccessTokenInvalid() {
            return TkTiktokApiClient.isAccessTokenInvalid(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    public static class PostStatusResult {
        private boolean success;
        private String status;
        private String failReason;
        private String errorCode;
        private List<String> publicPostIds;
        /** TikTok uploaded_bytes count; null when absent or not a valid int64. */
        private Long uploadedBytes;
        /** TikTok downloaded_bytes count; null when absent or invalid. */
        private Long downloadedBytes;

        public PostStatusResult(boolean success, String status, String failReason, String errorCode) {
            this(success, status, failReason, errorCode, Collections.emptyList());
        }

        public PostStatusResult(boolean success, String status, String failReason, String errorCode,
                                List<String> publicPostIds) {
            this(success, status, failReason, errorCode, publicPostIds, null);
        }

        public PostStatusResult(boolean success, String status, String failReason, String errorCode,
                                List<String> publicPostIds, Long uploadedBytes) {
            this(success, status, failReason, errorCode, publicPostIds, uploadedBytes, null);
        }

        public boolean isAccessTokenInvalid() {
            return TkTiktokApiClient.isAccessTokenInvalid(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    public static class VideoQueryResult {
        private boolean success;
        private String shareUrl;
        private String embedLink;
        private String failReason;
        private String errorCode;
        private List<VideoInfo> videos;

        public VideoQueryResult(boolean success, String shareUrl, String failReason, String errorCode) {
            this(success, shareUrl, null, failReason, errorCode,
                    StrUtil.isBlank(shareUrl) ? Collections.emptyList()
                            : Collections.singletonList(new VideoInfo(null, null, null, shareUrl, null,
                            null, null, null, null, null, null, null, null, null, null, null)));
        }

        public List<VideoInfo> getVideos() {
            return videos == null ? Collections.emptyList() : videos;
        }

        public boolean isAccessTokenInvalid() {
            return TkTiktokApiClient.isAccessTokenInvalid(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    public static class VideoListResult {
        private boolean success;
        private List<VideoInfo> videos;
        private Long cursor;
        private boolean hasMore;
        private String failReason;
        private String errorCode;

        public boolean isAccessTokenInvalid() {
            return TkTiktokApiClient.isAccessTokenInvalid(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    public static class VideoInfo {
        private String id;
        private Long createTime;
        private String coverImageUrl;
        private String shareUrl;
        private String videoDescription;
        private Integer duration;
        private Integer height;
        private Integer width;
        private String title;
        private String embedHtml;
        private String embedLink;
        private Long likeCount;
        private Long commentCount;
        private Long shareCount;
        private Long viewCount;
        private Boolean aigc;

        public VideoInfo(String id, Long createTime, String coverImageUrl, String shareUrl,
                         String videoDescription, Integer duration, Integer height, Integer width,
                         String title, String embedHtml, String embedLink, Long likeCount,
                         Long commentCount, Long shareCount, Boolean aigc) {
            this(id, createTime, coverImageUrl, shareUrl, videoDescription, duration, height, width,
                    title, embedHtml, embedLink, likeCount, commentCount, shareCount, null, aigc);
        }
    }

    @Data
    @AllArgsConstructor
    public static class TokenRefreshResult {
        private boolean success;
        private String accessToken;
        private String refreshToken;
        private Long accessTokenExpiresIn;
        private Long refreshTokenExpiresIn;
        private String scopes;
        private String openId;
        private String errorCode;
        private String failReason;

        static TokenRefreshResult failure(String errorCode, String failReason) {
            return new TokenRefreshResult(false, null, null, null, null, null, null, errorCode, failReason);
        }
    }

}
