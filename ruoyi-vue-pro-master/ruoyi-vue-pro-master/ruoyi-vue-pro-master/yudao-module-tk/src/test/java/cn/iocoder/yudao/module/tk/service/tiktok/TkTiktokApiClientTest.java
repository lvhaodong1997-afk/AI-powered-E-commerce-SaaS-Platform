package cn.iocoder.yudao.module.tk.service.tiktok;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.service.config.TkApiKeyConfigService;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TkTiktokApiClientTest {

    @Test
    void dualQrFormsUseSeparateKeysAndScopesWithoutChangingRegularQr() throws Exception {
        TkApiKeyConfigService config = mock(TkApiKeyConfigService.class);
        when(config.getValue("TIKTOK", "client-key")).thenReturn("key-a");
        when(config.getValue("TIKTOK_B", "client-key")).thenReturn("key-b");
        when(config.getValueOrDefault(eq("TIKTOK"), eq("default-scopes"), anyString())).thenReturn("legacy.scope");
        TkTiktokMediaTransfer transfer = mock(TkTiktokMediaTransfer.class);
        String endpoint = "https://open.tiktokapis.com/v2/oauth/get_qrcode/";
        String form = "application/x-www-form-urlencoded";
        when(transfer.post(eq(endpoint), isNull(), eq(form), anyString()))
                .thenReturn(new TkTiktokMediaTransfer.ApiResponse(200, "application/json", "{}"));
        TkTiktokApiClient a = new TkTiktokApiClient(transfer);
        ReflectionTestUtils.setField(a, "configService", config);
        a.forChannel("B").createQrCode("first", "user.info.basic,video.publish,video.upload");
        a.createQrCode("second", "user.info.basic,video.list");
        a.createQrCode("regular");
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(transfer, times(3)).post(eq(endpoint), isNull(), eq(form), body.capture());
        String[] expected = {"client_key=key-b&scope=user.info.basic%2Cvideo.publish%2Cvideo.upload&state=first",
                "client_key=key-a&scope=user.info.basic%2Cvideo.list&state=second",
                "client_key=key-a&scope=legacy.scope&state=regular"};
        for (int i = 0; i < expected.length; i++) {
            String[] fields = body.getAllValues().get(i).split("&");
            Arrays.sort(fields);
            assertEquals(expected[i], String.join("&", fields));
        }
    }

    @Test
    void secondChannelDoesNotMutateLegacyCredentials() {
        TkApiKeyConfigService config = mock(TkApiKeyConfigService.class);
        when(config.getValue("TIKTOK", "client-key")).thenReturn("key-a");
        when(config.getValue("TIKTOK_B", "client-key")).thenReturn("key-b");
        when(config.getValue("TIKTOK_B", "client-secret")).thenReturn("secret-b");
        TkTiktokApiClient legacy = new TkTiktokApiClient();
        ReflectionTestUtils.setField(legacy, "configService", config);

        TkTiktokApiClient next = legacy.forChannel("B");
        assertEquals("key-b", next.getClientKey());
        assertEquals("secret-b", next.getClientSecret());
        assertEquals("key-a", legacy.getClientKey());
    }

    @Test
    void durableStatusQueryMakesExactlyOneTransportCallOnTimeoutOrRateLimit() throws Exception {
        TkTiktokMediaTransfer timeoutTransfer = mock(TkTiktokMediaTransfer.class);
        when(timeoutTransfer.post(anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new java.net.SocketTimeoutException("timeout"));
        assertThrows(RuntimeException.class,
                () -> new TkTiktokApiClient(timeoutTransfer).fetchPostStatusOnce("token", "publish"));
        verify(timeoutTransfer).post(anyString(), anyString(), anyString(), anyString());
        org.mockito.Mockito.verifyNoMoreInteractions(timeoutTransfer);

        TkTiktokMediaTransfer limitedTransfer = mock(TkTiktokMediaTransfer.class);
        when(limitedTransfer.post(anyString(), anyString(), anyString(), anyString())).thenReturn(
                new TkTiktokMediaTransfer.ApiResponse(429, "application/json",
                        "{\"error\":{\"code\":\"rate_limit_exceeded\",\"message\":\"limit\"}}"));
        assertThrows(TkTiktokApiClient.TikTokApiException.class,
                () -> new TkTiktokApiClient(limitedTransfer).fetchPostStatusOnce("token", "publish"));
        verify(limitedTransfer).post(anyString(), anyString(), anyString(), anyString());
        org.mockito.Mockito.verifyNoMoreInteractions(limitedTransfer);
    }

    @Test
    void parsesPullDownloadProgressWithoutInventingUnknownBytes() {
        for (String bytes : new String[]{"0", "4294967296"}) {
            TkTiktokApiClient.PostStatusResult result = TkTiktokApiClient.parsePostStatusResult(JsonUtils.parseTree(
                    "{\"error\":{\"code\":\"ok\"},\"data\":{\"status\":\"PROCESSING_DOWNLOAD\",\"downloaded_bytes\":" + bytes + "}}"));
            assertEquals("PROCESSING_DOWNLOAD", result.getStatus());
            assertEquals(Long.valueOf(bytes), result.getDownloadedBytes());
            assertNull(result.getUploadedBytes());
        }
        for (String bytes : new String[]{"null", "-1", "1.5", "\"42\"", "9223372036854775808"}) {
            assertNull(TkTiktokApiClient.parsePostStatusResult(JsonUtils.parseTree(
                    "{\"error\":{\"code\":\"ok\"},\"data\":{\"downloaded_bytes\":" + bytes + "}}")).getDownloadedBytes());
        }
        assertNull(new TkTiktokApiClient.PostStatusResult(true, "PROCESSING", null, null,
                java.util.Collections.emptyList(), 10L).getDownloadedBytes());
    }

    @Test
    void rejectsHtmlUpstreamResponseAsStructuredRetryableFailure() {
        TkTiktokApiClient.TikTokApiException error = assertThrows(
                TkTiktokApiClient.TikTokApiException.class,
                () -> TkTiktokApiClient.parseJsonResponse(503, "text/html",
                        "<HTML><TITLE>Service Unavailable</TITLE>Reference #15.abc</HTML>"));

        assertEquals(503, error.getStatus());
        assertEquals("text/html", error.getContentType());
        assertTrue(error.isRetryable());
        assertTrue(error.getMessage().contains("HTTP 503"));
        assertFalse(error.getMessage().contains("JsonParseException"));

        TkTiktokApiClient.TikTokApiException jsonError = assertThrows(
                TkTiktokApiClient.TikTokApiException.class,
                () -> TkTiktokApiClient.parseJsonResponse(503, "application/json",
                        "{\"error\":{\"code\":\"service_unavailable\"}}"));
        assertTrue(jsonError.isRetryable());
    }

    @Test
    void keepsHttp400JsonForBusinessErrorParsingWithoutMarkingItRetryable() {
        JsonNode response = TkTiktokApiClient.parseJsonResponse(400, "application/json;charset=UTF-8",
                "{\"error\":{\"code\":\"invalid_param\",\"message\":\"bad request\"}}");

        TkTiktokApiClient.PublishResult result = TkTiktokApiClient.parsePublishResult(response);

        assertFalse(result.isSuccess());
        assertEquals("invalid_param", result.getErrorCode());
    }

    @Test
    void retriesOnlyTransientQueryFailuresAndDoesNotRetryBusinessFailures() {
        AtomicInteger attempts = new AtomicInteger();
        JsonNode result = TkTiktokApiClient.executeQueryWithRetry("creator_info", () -> {
            if (attempts.incrementAndGet() < 3) {
                throw new TkTiktokApiClient.TikTokApiException(503, "text/html", true, "temporary");
            }
            return JsonUtils.parseTree("{\"ok\":true}");
        }, new long[]{0, 0, 0});

        assertTrue(result.path("ok").asBoolean());
        assertEquals(3, attempts.get());

        AtomicInteger businessAttempts = new AtomicInteger();
        TkTiktokApiClient.TikTokApiException businessError = assertThrows(
                TkTiktokApiClient.TikTokApiException.class,
                () -> TkTiktokApiClient.executeQueryWithRetry("creator_info", () -> {
                    businessAttempts.incrementAndGet();
                    throw new TkTiktokApiClient.TikTokApiException(400, "application/json", false, "bad request");
                }, new long[]{0, 0, 0}));

        assertEquals(400, businessError.getStatus());
        assertEquals(1, businessAttempts.get());
    }

    @Test
    void rejectsEmptyResponseWithoutAttemptingJsonParsing() {
        TkTiktokApiClient.TikTokApiException error = assertThrows(
                TkTiktokApiClient.TikTokApiException.class,
                () -> TkTiktokApiClient.parseJsonResponse(200, "application/json", ""));

        assertEquals(200, error.getStatus());
        assertFalse(error.isRetryable());
        assertTrue(error.getMessage().contains("empty"));
    }

    @Test
    void parseTokenRefreshExtractsRotatedTokensAndExpiry() {
        TkTiktokApiClient.TokenRefreshResult result = TkTiktokApiClient.parseTokenRefresh(JsonUtils.parseTree(
                "{\"access_token\":\"access-new\",\"expires_in\":86400,\"open_id\":\"open-1\","
                        + "\"refresh_expires_in\":31536000,\"refresh_token\":\"refresh-rotated\","
                        + "\"scope\":\"user.info.basic,video.publish\",\"token_type\":\"Bearer\"}"
        ));

        assertTrue(result.isSuccess());
        assertEquals("access-new", result.getAccessToken());
        assertEquals("refresh-rotated", result.getRefreshToken());
        assertEquals(86400L, result.getAccessTokenExpiresIn());
        assertEquals(31536000L, result.getRefreshTokenExpiresIn());
        assertEquals("user.info.basic,video.publish", result.getScopes());
        assertEquals("open-1", result.getOpenId());
        assertNull(result.getErrorCode());
        assertNull(result.getFailReason());
    }

    @Test
    void parseTokenRefreshPreservesOauthErrorCodeAndLogId() {
        TkTiktokApiClient.TokenRefreshResult result = TkTiktokApiClient.parseTokenRefresh(JsonUtils.parseTree(
                "{\"error\":\"invalid_grant\",\"error_description\":\"Refresh token expired\",\"log_id\":\"log-123\"}"
        ));

        assertFalse(result.isSuccess());
        assertEquals("invalid_grant", result.getErrorCode());
        assertEquals("invalid_grant：Refresh token expired，log_id=log-123", result.getFailReason());
        assertNull(result.getAccessToken());
    }

    @Test
    void apiResultsClassifyOnlyExactAccessTokenInvalidErrors() {
        TkTiktokApiClient.CreatorInfo creatorInfo = TkTiktokApiClient.parseCreatorInfo(JsonUtils.parseTree(
                "{\"error\":{\"code\":\"access_token_invalid\",\"message\":\"expired\",\"log_id\":\"creator-log\"}}"
        ));
        TkTiktokApiClient.PublishResult publishResult = TkTiktokApiClient.parsePublishResult(JsonUtils.parseTree(
                "{\"error\":{\"code\":\"scope_not_authorized\",\"message\":\"missing scope\",\"log_id\":\"publish-log\"}}"
        ));
        TkTiktokApiClient.PostStatusResult statusResult = TkTiktokApiClient.parsePostStatusResult(JsonUtils.parseTree(
                "{\"error\":{\"code\":\"access_token_invalid\",\"message\":\"expired\",\"log_id\":\"status-log\"}}"
        ));

        assertEquals("access_token_invalid", creatorInfo.getErrorCode());
        assertTrue(creatorInfo.isAccessTokenInvalid());
        assertEquals("access_token_invalid：expired，log_id=creator-log", creatorInfo.getFailReason());
        assertEquals("scope_not_authorized", publishResult.getErrorCode());
        assertFalse(publishResult.isAccessTokenInvalid());
        assertEquals("access_token_invalid", statusResult.getErrorCode());
        assertTrue(statusResult.isAccessTokenInvalid());
    }

    @Test
    void parseUserInfoExtractsBasicProfile() {
        TkTiktokApiClient.UserInfo userInfo = TkTiktokApiClient.parseUserInfo(JsonUtils.parseTree(
                "{\"data\":{\"user\":{\"open_id\":\"open-1\",\"union_id\":\"union-1\",\"display_name\":\"Shop Main\",\"username\":\"shop_main\",\"avatar_url\":\"https://cdn.example/avatar.png\",\"follower_count\":1200,\"following_count\":80,\"likes_count\":45000,\"video_count\":23}},\"error\":{\"code\":\"ok\"}}"
        ));

        assertTrue(userInfo.isSuccess());
        assertEquals("open-1", userInfo.getOpenId());
        assertEquals("union-1", userInfo.getUnionId());
        assertEquals("Shop Main", userInfo.getDisplayName());
        assertEquals("shop_main", userInfo.getUsername());
        assertEquals("https://cdn.example/avatar.png", userInfo.getAvatarUrl());
        assertEquals(1200L, userInfo.getFollowerCount());
        assertEquals(80L, userInfo.getFollowingCount());
        assertEquals(45000L, userInfo.getLikesCount());
        assertEquals(23L, userInfo.getVideoCount());
    }

    @Test
    void userInfoFieldsRequestIncludesUsernameForAccountDisplay() {
        assertTrue(TkTiktokApiClient.userInfoFields().contains("username"));
    }

    @Test
    void legacyVideoInfoConstructorKeepsViewCountUnset() {
        TkTiktokApiClient.VideoInfo video = new TkTiktokApiClient.VideoInfo(
                "legacy-video", 1700000000L, null, null, null, 10,
                1080, 1920, "Legacy", null, null, 1L, 2L, 3L, false);

        assertNull(video.getViewCount());
        assertEquals(false, video.getAigc());
    }

    @Test
    void parseUserInfoReturnsFailureOnApiError() {
        TkTiktokApiClient.UserInfo userInfo = TkTiktokApiClient.parseUserInfo(JsonUtils.parseTree(
                "{\"error\":{\"code\":\"access_token_invalid\",\"message\":\"token invalid\",\"log_id\":\"abc\"}}"
        ));

        assertEquals(false, userInfo.isSuccess());
        assertEquals("access_token_invalid：token invalid，log_id=abc", userInfo.getFailReason());
        assertNull(userInfo.getDisplayName());
    }

    @Test
    void parsePostStatusExtractsPublicPostIds() {
        TkTiktokApiClient.PostStatusResult result = TkTiktokApiClient.parsePostStatusResult(JsonUtils.parseTree(
                "{\"data\":{\"status\":\"PUBLISH_COMPLETE\","
                        + "\"publicaly_available_post_id\":[1234123412345678567,1010102020203030303]},"
                        + "\"error\":{\"code\":\"ok\"}}"
        ));

        assertTrue(result.isSuccess());
        assertEquals("PUBLISH_COMPLETE", result.getStatus());
        assertEquals(Arrays.asList("1234123412345678567", "1010102020203030303"),
                result.getPublicPostIds());
    }

    @Test
    void parsePostStatusReturnsEmptyPublicPostIdsWhenTikTokOmitsField() {
        TkTiktokApiClient.PostStatusResult result = TkTiktokApiClient.parsePostStatusResult(JsonUtils.parseTree(
                "{\"data\":{\"status\":\"PROCESSING\"},\"error\":{\"code\":\"ok\"}}"
        ));

        assertTrue(result.isSuccess());
        assertTrue(result.getPublicPostIds().isEmpty());
        assertNull(result.getUploadedBytes());
    }

    @Test
    void parsePostStatusPreservesUploadedByteCountIncludingZeroAndInt64() {
        for (long uploadedBytes : new long[]{0L, 1L, 32_000_000L, 4_000_000_000L}) {
            TkTiktokApiClient.PostStatusResult result = TkTiktokApiClient.parsePostStatusResult(JsonUtils.parseTree(
                    "{\"data\":{\"status\":\"PROCESSING_UPLOAD\",\"uploaded_bytes\":" + uploadedBytes
                            + "},\"error\":{\"code\":\"ok\"}}"));

            assertTrue(result.isSuccess());
            assertEquals("PROCESSING_UPLOAD", result.getStatus());
            assertEquals(uploadedBytes, result.getUploadedBytes());
        }
    }

    @Test
    void parsePostStatusDoesNotTurnInvalidOrUnknownProgressIntoZero() {
        for (String progress : Arrays.asList("null", "\"unknown\"", "true", "32000000.5",
                "9223372036854775808")) {
            TkTiktokApiClient.PostStatusResult result = TkTiktokApiClient.parsePostStatusResult(JsonUtils.parseTree(
                    "{\"data\":{\"status\":\"PROCESSING_UPLOAD\",\"uploaded_bytes\":" + progress
                            + "},\"error\":{\"code\":\"ok\"}}"));

            assertNull(result.getUploadedBytes());
        }
    }

    @Test
    void legacyPostStatusConstructorsKeepProgressUnknownAndPublicIdsIntact() {
        TkTiktokApiClient.PostStatusResult shortResult = new TkTiktokApiClient.PostStatusResult(
                false, "FAILED", "expired", "access_token_invalid");
        TkTiktokApiClient.PostStatusResult withIds = new TkTiktokApiClient.PostStatusResult(
                true, "PUBLISH_COMPLETE", null, null, Arrays.asList("123", "456"));

        assertNull(shortResult.getUploadedBytes());
        assertTrue(shortResult.getPublicPostIds().isEmpty());
        assertTrue(shortResult.isAccessTokenInvalid());
        assertNull(withIds.getUploadedBytes());
        assertEquals(Arrays.asList("123", "456"), withIds.getPublicPostIds());
    }

    @Test
    void parseVideoQueryExtractsFirstAvailableShareUrl() {
        TkTiktokApiClient.VideoQueryResult result = TkTiktokApiClient.parseVideoQueryResult(JsonUtils.parseTree(
                "{\"data\":{\"videos\":["
                        + "{\"id\":\"123\",\"share_url\":\"https://www.tiktok.com/@demo/video/123\"}]},"
                        + "\"error\":{\"code\":\"ok\"}}"
        ));

        assertTrue(result.isSuccess());
        assertEquals("https://www.tiktok.com/@demo/video/123", result.getShareUrl());
    }

    @Test
    void parseVideoQueryPreservesAllVideoMetadata() {
        TkTiktokApiClient.VideoQueryResult result = TkTiktokApiClient.parseVideoQueryResult(JsonUtils.parseTree(
                "{\"data\":{\"videos\":["
                        + "{\"id\":\"123\",\"share_url\":\"https://www.tiktok.com/@demo/video/123\","
                        + "\"embed_link\":\"https://www.tiktok.com/static/profile-video?id=123\","
                        + "\"title\":\"First\",\"duration\":12,\"create_time\":1700000000},"
                        + "{\"id\":\"456\",\"share_url\":\"https://www.tiktok.com/@demo/video/456\","
                        + "\"embed_link\":\"https://www.tiktok.com/static/profile-video?id=456\","
                        + "\"title\":\"Second\",\"duration\":24,\"create_time\":1700000010}]},"
                        + "\"error\":{\"code\":\"ok\"}}"
        ));

        assertEquals(2, result.getVideos().size());
        assertEquals("123", result.getVideos().get(0).getId());
        assertEquals("https://www.tiktok.com/static/profile-video?id=123",
                result.getVideos().get(0).getEmbedLink());
        assertEquals("Second", result.getVideos().get(1).getTitle());
        assertEquals(24, result.getVideos().get(1).getDuration());
    }

    @Test
    void listVideosRequestsAndParsesAllEngagementCounts() throws Exception {
        TkTiktokMediaTransfer transfer = mock(TkTiktokMediaTransfer.class);
        when(transfer.post(anyString(), anyString(), anyString(), anyString())).thenReturn(
                new TkTiktokMediaTransfer.ApiResponse(200, "application/json", "{\"data\":{\"videos\":[{\"id\":\"latest\","
                + "\"view_count\":98765,\"like_count\":1234,\"comment_count\":56,\"share_count\":78}],"
                + "\"has_more\":false},\"error\":{\"code\":\"ok\"}}"));

        TkTiktokApiClient.VideoListResult result = new TkTiktokApiClient(transfer).listVideos("test-token", null, 20);

        ArgumentCaptor<String> url = ArgumentCaptor.forClass(String.class);
        verify(transfer).post(url.capture(), anyString(), anyString(), anyString());
        String fields = URI.create(url.getValue()).getQuery().substring("fields=".length());
        for (String field : Arrays.asList("view_count", "like_count", "comment_count", "share_count")) {
            assertTrue(Arrays.asList(fields.split(",")).contains(field), "Missing requested field: " + field);
        }
        assertTrue(result.isSuccess());
        TkTiktokApiClient.VideoInfo video = result.getVideos().get(0);
        assertEquals(98765L, video.getViewCount());
        assertEquals(1234L, video.getLikeCount());
        assertEquals(56L, video.getCommentCount());
        assertEquals(78L, video.getShareCount());
    }

    @Test
    void parseVideoListDistinguishesMissingCountsFromZero() {
        TkTiktokApiClient.VideoListResult result = TkTiktokApiClient.parseVideoListResult(JsonUtils.parseTree(
                "{\"data\":{\"videos\":[{\"id\":\"latest\",\"view_count\":98765,\"comment_count\":0,\"share_count\":0},"
                        + "{\"id\":\"missing\"}],\"has_more\":false},"
                        + "\"error\":{\"code\":\"ok\"}}"
        ));

        assertTrue(result.isSuccess());
        assertEquals(98765L, result.getVideos().get(0).getViewCount());
        assertEquals(0L, result.getVideos().get(0).getCommentCount());
        assertEquals(0L, result.getVideos().get(0).getShareCount());
        assertNull(result.getVideos().get(1).getCommentCount());
        assertNull(result.getVideos().get(1).getShareCount());
    }

    @Test
    void uploadVideoChunksClassifies403AsExpiredUploadUrl() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/upload", exchange -> exchange.sendResponseHeaders(403, -1));
        server.start();
        try {
            TkTiktokApiClient.UploadException error = org.junit.jupiter.api.Assertions.assertThrows(
                    TkTiktokApiClient.UploadException.class,
                    () -> new TkTiktokApiClient().uploadVideoChunks(
                            "http://localhost:" + server.getAddress().getPort() + "/upload",
                            new byte[]{1, 2, 3}, 3, 1));

            assertEquals(403, error.getStatus());
            assertTrue(error.isUploadUrlExpired());
            assertTrue(error.isRecoverable());
            assertFalse(new TkTiktokApiClient.UploadException(400).isRecoverable());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void fileUploadStreamsMimeAndRangeAndRetriesTransientServerError() throws Exception {
        Path video = Files.createTempFile("tiktok-upload", ".mov");
        Files.write(video, new byte[]{1, 2, 3, 4});
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/upload", exchange -> {
            int request = requests.incrementAndGet();
            if (request == 1) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
                return;
            }
            assertEquals("video/quicktime", exchange.getRequestHeaders().getFirst("Content-Type"));
            assertEquals("4", exchange.getRequestHeaders().getFirst("Content-Length"));
            assertEquals("bytes 0-3/4", exchange.getRequestHeaders().getFirst("Content-Range"));
            exchange.sendResponseHeaders(201, -1);
            exchange.close();
        });
        server.start();
        try {
            new TkTiktokApiClient().resumeUploadVideoChunks(
                    "http://localhost:" + server.getAddress().getPort() + "/upload", video, "video/quicktime",
                    0L, () -> { }, deadline -> 0L);
            assertEquals(2, requests.get());
        } finally {
            server.stop(0);
            Files.deleteIfExists(video);
        }
    }

}
