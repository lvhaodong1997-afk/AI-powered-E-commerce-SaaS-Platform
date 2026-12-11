package cn.iocoder.yudao.module.tk.service.open.platform;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;

public interface TkOpenPublishPlatformAdapter {

    String platform();
    default String applicationKey() {
        return platform();
    }
    default TkOpenPublishPlatformAdapter forSecondaryApplication() {
        throw new IllegalStateException("Secondary application is not configured");
    }
    boolean isConfigured();
    String buildAuthorizeUrl(String state, String redirectUri);
    OAuthTokenResult exchangeCode(String code, String redirectUri);
    QrCodeResult createQrCode(String state);
    QrStatusResult checkQrCode(String token);
    PlatformUser queryUserInfo(String accessToken);
    OAuthTokenResult refreshAccessToken(String refreshToken);
    CreatorCapabilities queryCreatorInfo(String accessToken);
    PublishInitResult initVideoPost(String accessToken, String postMode, Map<String, Object> payload);
    default PublishInitResult initPhotoPost(String accessToken, String postMode, Map<String, Object> payload) {
        return initVideoPost(accessToken, postMode, payload);
    }
    void uploadVideo(String uploadUrl, Path videoFile, String contentType);
    default void uploadVideo(String uploadUrl, Path videoFile, String contentType, Runnable beforeChunk) {
        beforeChunk.run();
        uploadVideo(uploadUrl, videoFile, contentType);
    }
    default void uploadVideo(String uploadUrl, Path videoFile, String contentType, Runnable beforeChunk,
                             LongFunction<Long> queryUploadedBytes) {
        uploadVideo(uploadUrl, videoFile, contentType, beforeChunk);
    }
    default void resumeUploadVideo(String uploadUrl, Path videoFile, String contentType, long uploadedBytes) {
        throw new UnsupportedOperationException("Platform does not support upload resume");
    }
    default void resumeUploadVideo(String uploadUrl, Path videoFile, String contentType, long uploadedBytes,
                                   Runnable beforeChunk) {
        beforeChunk.run();
        resumeUploadVideo(uploadUrl, videoFile, contentType, uploadedBytes);
    }
    default void resumeUploadVideo(String uploadUrl, Path videoFile, String contentType, long uploadedBytes,
                                   Runnable beforeChunk, LongFunction<Long> queryUploadedBytes) {
        resumeUploadVideo(uploadUrl, videoFile, contentType, uploadedBytes, beforeChunk);
    }
    PublishStatusResult fetchPostStatus(String accessToken, String publishId);
    default PublishStatusResult fetchPostStatus(String accessToken, String publishId, long deadlineNanos) {
        throw new UnsupportedOperationException("Platform does not support bounded upload progress queries");
    }
    RecentVideosResult listRecentVideos(String accessToken, Long cursor, Integer maxCount);
    VideoMetricsResult queryVideoMetrics(String accessToken, String publicPostId);
    default Map<String, VideoMetricsResult> queryVideoMetrics(String accessToken, List<String> publicPostIds) {
        Map<String, VideoMetricsResult> result = new LinkedHashMap<>();
        if (publicPostIds == null) {
            return result;
        }
        for (String publicPostId : publicPostIds) {
            if (publicPostId != null && !publicPostId.trim().isEmpty()) {
                result.put(publicPostId, queryVideoMetrics(accessToken, publicPostId));
            }
        }
        return result;
    }
    String defaultPostMode();
    String verifiedPullDomain();

    @Data
    @AllArgsConstructor
    class OAuthTokenResult {
        private boolean success;
        private String accessToken;
        private String refreshToken;
        private Long accessTokenExpiresIn;
        private Long refreshTokenExpiresIn;
        private String scopes;
        private String openId;
        private String errorCode;
        private String failReason;
    }

    @Data
    @AllArgsConstructor
    class PlatformUser {
        private boolean success;
        private String openId;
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
        private String failReason;
        private String errorCode;

        public PlatformUser(boolean success, String openId, String displayName, String username,
                            String avatarUrl, String failReason) {
            this(success, openId, displayName, username, avatarUrl, null, null, null,
                    null, null, null, null, failReason, null);
        }

        public boolean isAccessTokenInvalid() {
            return "access_token_invalid".equals(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    class QrCodeResult {
        private boolean success;
        private String token;
        private String url;
        private String failReason;
    }

    @Data
    @AllArgsConstructor
    class QrStatusResult {
        private boolean success;
        private String status;
        private String authorizationCode;
        private String clientTicket;
        private String failReason;
    }

    @Data
    @AllArgsConstructor
    class CreatorCapabilities {
        private boolean success;
        private String failReason;
        private List<String> privacyLevelOptions;
        private boolean commentDisabled;
        private boolean duetDisabled;
        private boolean stitchDisabled;
        private String errorCode;

        public boolean isAccessTokenInvalid() {
            return "access_token_invalid".equals(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    class PublishInitResult {
        private boolean success;
        private String publishId;
        private String uploadUrl;
        private String failReason;
        private String errorCode;

        public boolean isAccessTokenInvalid() {
            return "access_token_invalid".equals(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    class PublishStatusResult {
        private boolean success;
        private String status;
        private String failReason;
        private String errorCode;
        private List<String> publicPostIds;
        /** Uploaded byte count; null means the platform did not report progress. */
        private Long uploadedBytes;
        private Long downloadedBytes;

        public PublishStatusResult(boolean success, String status, String failReason, String errorCode) {
            this(success, status, failReason, errorCode, java.util.Collections.emptyList());
        }

        public PublishStatusResult(boolean success, String status, String failReason, String errorCode,
                                   List<String> publicPostIds) {
            this(success, status, failReason, errorCode, publicPostIds, null);
        }

        public PublishStatusResult(boolean success, String status, String failReason, String errorCode,
                                   List<String> publicPostIds, Long uploadedBytes) {
            this(success, status, failReason, errorCode, publicPostIds, uploadedBytes, null);
        }

        public boolean isAccessTokenInvalid() {
            return "access_token_invalid".equals(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    class RecentVideosResult {
        private boolean success;
        private List<RecentVideo> videos;
        private Long cursor;
        private boolean hasMore;
        private String failReason;
        private String errorCode;

        public List<RecentVideo> getVideos() {
            return videos == null ? Collections.emptyList() : videos;
        }

        public boolean isAccessTokenInvalid() {
            return "access_token_invalid".equals(errorCode);
        }
    }

    @Data
    @AllArgsConstructor
    class RecentVideo {
        private String publicPostId;
        private Long createTime;
        private String title;
        private String description;
        private Integer duration;
        private String shareUrl;
    }

    @Data
    @AllArgsConstructor
    class VideoMetricsResult {
        private boolean success;
        private String publicPostId;
        private String shareUrl;
        private Long viewCount;
        private Long likeCount;
        private Long commentCount;
        private Long shareCount;
        private String failReason;
        private String errorCode;
        private Long publishedAtEpochSeconds;

        public VideoMetricsResult(boolean success, String publicPostId, String shareUrl, Long viewCount,
                                  Long likeCount, Long commentCount, Long shareCount, String failReason,
                                  String errorCode) {
            this(success, publicPostId, shareUrl, viewCount, likeCount, commentCount, shareCount,
                    failReason, errorCode, null);
        }

        public boolean isAccessTokenInvalid() {
            return "access_token_invalid".equals(errorCode);
        }
    }
}
