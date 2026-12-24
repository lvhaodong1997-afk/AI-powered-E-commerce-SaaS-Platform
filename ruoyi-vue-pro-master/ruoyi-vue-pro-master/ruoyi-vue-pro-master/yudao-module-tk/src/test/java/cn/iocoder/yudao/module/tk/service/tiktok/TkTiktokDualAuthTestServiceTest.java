package cn.iocoder.yudao.module.tk.service.tiktok;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.TkTiktokAuthController;
import cn.iocoder.yudao.module.tk.service.config.TkApiKeyConfigService;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokDualAuthTestService.Status;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.fppt.jedismock.RedisServer;
import org.junit.jupiter.api.*;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.spring.data.connection.RedissonConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Clock;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TkTiktokDualAuthTestServiceTest {
    private static final String B = "user.info.basic,video.publish,video.upload";
    private static final String A = "user.info.basic,video.list";
    private static RedisServer server;
    private static RedissonClient client;
    private static StringRedisTemplate redis;
    private final TkTiktokApiClient a = mock(TkTiktokApiClient.class), b = mock(TkTiktokApiClient.class);
    private final TkDataScopeService scopes = mock(TkDataScopeService.class);
    private final TkTiktokTokenCipher cipher = new TkTiktokTokenCipher();
    private final AtomicLong now = new AtomicLong(100000L);
    private final Clock clock = mock(Clock.class);
    private final MockMultipartFile file = new MockMultipartFile("file", "demo.mp4", "video/mp4",
            new byte[]{0,0,0,12,'f','t','y','p','i','s','o','m'});
    private TkTiktokDualAuthTestService flow;

    @BeforeAll
    static void redisStart() throws Exception {
        server = RedisServer.newRedisServer().start();
        Config config = new Config();
        config.useSingleServer().setAddress("redis://127.0.0.1:" + server.getBindPort())
                .setConnectionMinimumIdleSize(1).setConnectionPoolSize(2);
        client = Redisson.create(config);
        RedissonConnectionFactory factory = new RedissonConnectionFactory(client);
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll
    static void redisStop() throws Exception {
        if (client != null) client.shutdown();
        if (server != null) server.stop();
    }

    private TkTiktokDualAuthTestService service() {
        return new TkTiktokDualAuthTestService(a, cipher, scopes, redis, 12, 19, 55, clock);
    }

    @BeforeEach
    void setup() {
        redis.delete("tk:dual-test:v1:55:12:19");
        when(clock.millis()).thenAnswer(i -> now.get());
        when(scopes.getCurrentScope()).thenReturn(new TkUserScope(19L, 12L, "TENANT_ADMIN", 5L));
        TkApiKeyConfigService config = mock(TkApiKeyConfigService.class);
        when(config.getValue("TIKTOK", "token-secret")).thenAnswer(i -> {
            assertEquals(55L, TenantContextHolder.getTenantId());
            return "local-unit-test-only";
        });
        ReflectionTestUtils.setField(cipher, "configService", config);
        when(a.forChannel("B")).thenReturn(b);
        stub(a, "a", A);
        stub(b, "b", B);
        flow = service();
    }

    private ObjectNode json() { return (ObjectNode) JsonUtils.parseTree("{}"); }

    private ObjectNode grant(String app, String scope, int seconds) {
        return json().put("open_id", "id-" + app).put("access_token", "access-" + app).put("scope", scope)
                .put("refresh_token", "refresh-" + app).put("expires_in", seconds).put("refresh_expires_in", 20000);
    }

    private void stub(TkTiktokApiClient client, String app, String scope) {
        when(client.isConfigured()).thenReturn(true);
        when(client.getClientKey()).thenReturn("key-" + app);
        when(client.createQrCode(anyString(), eq(scope))).thenReturn(json().put("token", "qr-" + app)
                .put("scan_qrcode_url", "aweme://authorize?authType=100&client_key=key-" + app + "&client_ticket=tobefilled&other=1"));
        when(client.exchangeCode("code-" + app, null, null)).thenReturn(grant(app, scope, 3600));
        when(client.queryBasicIdentity("access-" + app)).thenReturn(TkTiktokApiClient.parseUserInfo(JsonUtils.parseTree(
                "{\"error\":{\"code\":\"ok\"},\"data\":{\"user\":{\"display_name\":\"Same nickname\",\"open_id\":\"id-" + app + "\"}}}")));
    }

    private String ticket(Status s) {
        return UriComponentsBuilder.fromUriString(s.getQrUrl()).build().getQueryParams().getFirst("client_ticket");
    }

    private Status poll(Status s) {
        now.addAndGet(3500);
        return flow.status(s.getId());
    }

    private Status confirm(Status s) {
        boolean first = s.getPhase().equals("B");
        String app = first ? "b" : "a";
        when((first ? b : a).checkQrCode("qr-" + app)).thenReturn(json().put("status", "confirmed")
                .put("client_ticket", ticket(s)).put("redirect_uri", "https://test.example/?code=code-" + app));
        return poll(s);
    }

    private Status ready() {
        Status first = flow.start();
        assertEquals("B", first.getPhase());
        Status second = confirm(first);
        assertEquals("A", second.getPhase());
        assertTrue(second.isPublisherGranted());
        assertNotEquals(ticket(first), ticket(second));
        assertTrue(second.getQrUrl().startsWith("aweme://authorize?authType=100&client_key=key-a&client_ticket="));
        Status completed = confirm(second);
        assertEquals("READY", completed.getPhase());
        assertNull(completed.getQrUrl());
        assertTrue(completed.isStatsGranted());
        assertNull(completed.getViews());
        return completed;
    }

    private void inbox(String token) {
        when(b.initVideoPost(eq(token), eq("UPLOAD_TO_INBOX"), anyMap())).thenReturn(
                new TkTiktokApiClient.PublishResult(true, "post-1", "https://upload.example/1", null, null));
    }

    private String send() {
        Status s = ready();
        inbox("access-b");
        assertEquals("PENDING", flow.draft(s.getId(), file, true).getPhase());
        verify(b).uploadVideoChunks(eq("https://upload.example/1"), any(byte[].class), eq(12), eq(1));
        verify(a, never()).initVideoPost(anyString(), anyString(), anyMap());
        return s.getId();
    }

    private TkTiktokApiClient.VideoQueryResult video(String item) {
        return TkTiktokApiClient.parseVideoQueryResult(JsonUtils.parseTree(
                "{\"error\":{\"code\":\"ok\"},\"data\":{\"videos\":[" + item + "]}}"));
    }

    private void published(String token) {
        when(b.fetchPostStatusOnce(token, "post-1")).thenReturn(new TkTiktokApiClient.PostStatusResult(
                true, "PUBLISH_COMPLETE", null, null, Collections.singletonList("123")));
    }

    @Test
    void firstQrIsFromThePublisherNotOurMobileLoginPage() {
        Status first = flow.start();
        assertEquals("B", first.getPhase());
        assertTrue(first.getQrUrl().startsWith("aweme://authorize?authType=100&client_key=key-b&client_ticket="));
        assertTrue(first.getQrUrl().endsWith("&other=1"));
        assertNotEquals("tobefilled", ticket(first));
        verify(a, never()).createQrCode(anyString(), anyString());
        when(b.checkQrCode("qr-b")).thenReturn(json().put("status", "new").put("client_ticket", ""),
                json().put("status", "scanned").put("client_ticket", ticket(first)));
        assertFalse(poll(first).isScanned());
        assertTrue(poll(first).isScanned());
        flow.status(first.getId());
        verify(b, times(2)).checkQrCode("qr-b");
        verify(b, never()).exchangeCode(anyString(), any(), any());
    }

    @Test
    void rejectsBrowserLoginWrongAppAndAmbiguousTickets() {
        for (String url : new String[]{"https://www.tiktok.com/login?client_key=key-b&client_ticket=x",
                "aweme://authorize?client_key=key-a&client_ticket=x", "aweme://other?client_key=key-b&client_ticket=x",
                "aweme://authorize?client_key=key-b&client_ticket=x&client_ticket=y"}) {
            when(b.createQrCode(anyString(), eq(B))).thenReturn(json().put("token", "qr-b").put("scan_qrcode_url", url));
            Status retry = flow.start();
            assertEquals("RETRY", retry.getPhase());
            assertNull(retry.getQrUrl());
            flow.close(retry.getId());
        }
    }

    @Test
    void staleCloseCannotRemoveANewerSessionAndRetryOnlyRenewsQr() {
        Status previous = flow.start();
        flow.close(previous.getId());
        Status current = flow.start();
        flow.close(previous.getId());
        assertNull(flow.status(previous.getId()));
        now.addAndGet(181000L);
        assertEquals("RETRY", flow.status(current.getId()).getPhase());
        Status retried = flow.retry(current.getId());
        assertEquals("B", retried.getPhase());
        assertNotEquals(ticket(current), ticket(retried));
        assertEquals(1619, retried.getRemainingSeconds());
        verify(b, never()).checkQrCode(anyString());
    }

    @Test
    void disabledByDefaultAndIsolatedByTenantUserAndRole() {
        assertFalse(new TkTiktokDualAuthTestService(a, cipher, scopes, redis, 0, 0, 0).available());
        assertFalse(new TkTiktokDualAuthTestService(a, cipher, scopes, redis, 12, 19, 0).available());
        String id = flow.start().getId();
        for (TkUserScope denied : new TkUserScope[]{new TkUserScope(19L, 99L, "TENANT_ADMIN", 5L),
                new TkUserScope(20L, 12L, "TENANT_ADMIN", 5L), new TkUserScope(19L, 12L, "TENANT_USER", 5L),
                new TkUserScope(19L, 12L, "PLATFORM_ADMIN", 5L)}) {
            when(scopes.getCurrentScope()).thenReturn(denied);
            assertFalse(flow.available());
            assertThrows(ServiceException.class, flow::start);
            assertThrows(ServiceException.class, () -> flow.status(id));
            assertThrows(ServiceException.class, () -> flow.retry(id));
            assertThrows(ServiceException.class, () -> flow.draft(id, file, true));
            assertThrows(ServiceException.class, () -> flow.verify(id));
            assertThrows(ServiceException.class, () -> flow.close(id));
        }
    }

    @Test
    void rejectsStaleTicketOrStateAndNeverExchangesThem() {
        Status initial = flow.start();
        when(b.checkQrCode("qr-b")).thenReturn(json().put("status", "confirmed").put("client_ticket", "other").put("code", "code-b"));
        assertEquals("RETRY", poll(initial).getPhase());
        Status next = flow.retry(initial.getId());
        assertNotEquals(ticket(initial), ticket(next));
        when(b.checkQrCode("qr-b")).thenReturn(json().put("status", "confirmed").put("client_ticket", ticket(next))
                .put("redirect_uri", "https://test.example/?code=code-b&state=other"));
        assertEquals("RETRY", poll(next).getPhase());
        verify(b, never()).exchangeCode(anyString(), any(), any());
    }

    @Test
    void secondCodeCanExpireOrBeDeclinedWithoutDiscardingB() {
        Status second = confirm(flow.start());
        for (String failure : new String[]{"expired", "cancelled"}) {
            when(a.checkQrCode("qr-a")).thenReturn(json().put("status", failure));
            Status expired = poll(second);
            assertEquals("RETRY", expired.getPhase());
            assertNull(expired.getQrUrl());
            assertTrue(expired.isPublisherGranted());
            Status next = flow.retry(expired.getId());
            assertEquals("A", next.getPhase());
            assertNotEquals(ticket(second), ticket(next));
            second = next;
        }
        assertEquals("READY", confirm(second).getPhase());
        verify(b).createQrCode(anyString(), eq(B));
        verify(b).exchangeCode("code-b", null, null);
    }

    @Test
    void rejectedOrMissingScopesDoNotFallBackToDefaults() {
        when(a.exchangeCode("code-a", null, null)).thenReturn(grant("a", "user.info.basic", 3600));
        Status denied = confirm(confirm(flow.start()));
        assertEquals("RETRY", denied.getPhase());
        assertTrue(denied.getNote().contains("video.list"));
        assertThrows(ServiceException.class, () -> flow.draft(denied.getId(), file, true));
    }

    @Test
    void encryptedPairSurvivesServiceRestartWithoutExposingCredentialsOrExtendingTtl() {
        TenantUtils.execute(12L, () -> {
            Status s = ready();
            String key = redis.keys("tk:dual-test:*").iterator().next();
            String stored = redis.opsForValue().get(key);
            assertTrue(stored.startsWith("aesgcm:"));
            assertFalse(stored.contains("access-a") || stored.contains("refresh-b"));
            assertTrue(redis.getExpire(key) > 0 && redis.getExpire(key) <= 1800);
            flow = service();
            Status recovered = flow.start();
            assertEquals(s.getId(), recovered.getId());
            assertEquals("READY", recovered.getPhase());
            String response = JsonUtils.toJsonString(recovered);
            assertFalse(response.contains("access-") || response.contains("refresh-") || response.contains("id-a"));
            assertEquals(12L, TenantContextHolder.getTenantId());
            now.addAndGet(1800001L);
            assertNull(flow.status(s.getId()));
            assertFalse(redis.hasKey(key));
        });
    }

    @Test
    void requiresConsentAndValidMp4AndNeverResendsAfterRestart() {
        String id = ready().getId();
        assertThrows(ServiceException.class, () -> flow.draft(id, file, false));
        assertThrows(ServiceException.class, () -> flow.draft(id, new MockMultipartFile("x", new byte[12]), true));
        assertThrows(ServiceException.class, () -> flow.verify(id));
        inbox("access-b");
        flow.draft(id, file, true);
        flow = service();
        assertEquals("PENDING", flow.start().getPhase());
        assertThrows(ServiceException.class, () -> flow.draft(id, file, true));
        verify(b).initVideoPost(anyString(), eq("UPLOAD_TO_INBOX"), anyMap());
        flow.close(id);
        assertNull(flow.status(id));
        assertTrue(redis.keys("tk:dual-test:*").isEmpty());
    }

    @Test
    void refreshesEachGrantOnlyOnItsOwnChannelAndSavesRotatedTokens() {
        when(b.exchangeCode("code-b", null, null)).thenReturn(grant("b", B, 120));
        when(a.exchangeCode("code-a", null, null)).thenReturn(grant("a", A, 120));
        String id = ready().getId();
        now.addAndGet(130000);
        when(b.refreshAccessToken("refresh-b")).thenReturn(new TkTiktokApiClient.TokenRefreshResult(
                true, "new-b", "next-b", 180L, 3600L, B, "id-b", null, null));
        when(a.refreshAccessToken("refresh-a")).thenReturn(new TkTiktokApiClient.TokenRefreshResult(
                true, "new-a", "next-a", 3600L, 3600L, A, "id-a", null, null));
        inbox("new-b");
        assertEquals("PENDING", flow.draft(id, file, true).getPhase());
        verify(a, never()).refreshAccessToken(anyString());
        now.addAndGet(190000);
        flow = service();
        when(b.refreshAccessToken("next-b")).thenReturn(new TkTiktokApiClient.TokenRefreshResult(
                true, "latest-b", "new-refresh-b", 3600L, 3600L, B, "id-b", null, null));
        published("latest-b");
        when(a.queryVideoShareUrl(eq("new-a"), anyList())).thenReturn(video("{\"id\":\"123\",\"view_count\":5}"));
        assertEquals("VERIFIED", flow.verify(id).getPhase());
        verify(a).refreshAccessToken("refresh-a");
        verify(b).refreshAccessToken("refresh-b");
        verify(b).refreshAccessToken("next-b");
        verify(b, never()).queryVideoShareUrl(anyString(), anyList());
    }

    @Test
    void changedIdentityOnRefreshCannotPublish() {
        when(b.exchangeCode("code-b", null, null)).thenReturn(grant("b", B, 120));
        String id = ready().getId();
        now.addAndGet(130000);
        when(b.refreshAccessToken("refresh-b")).thenReturn(new TkTiktokApiClient.TokenRefreshResult(
                true, "wrong", "other", 3600L, 3600L, B, "id-other", null, null));
        assertEquals("FAILED", flow.draft(id, file, true).getPhase());
        verify(b, never()).initVideoPost(anyString(), anyString(), anyMap());
    }

    @Test
    void noPublicVideoDoesNotQueryAOrInferMismatch() {
        String id = send();
        when(b.fetchPostStatusOnce("access-b", "post-1")).thenReturn(
                new TkTiktokApiClient.PostStatusResult(true, "PUBLISH_COMPLETE", null, null));
        assertEquals("PENDING", flow.verify(id).getPhase());
        verify(a, never()).queryVideoShareUrl(anyString(), anyList());
        assertThrows(ServiceException.class, () -> flow.verify(id));
    }

    @Test
    void matchesExactPublicVideoAndDistinguishesZeroFromMissingViews() {
        String id = send();
        published("access-b");
        when(a.queryVideoShareUrl("access-a", Collections.singletonList("123"))).thenReturn(
                video("{\"id\":\"999\",\"view_count\":4}"), video("{\"id\":\"123\"}"), video("{\"id\":\"123\",\"view_count\":0}"));
        assertEquals("PENDING", flow.verify(id).getPhase());
        now.addAndGet(11000);
        assertNull(flow.verify(id).getViews());
        now.addAndGet(11000);
        Status result = flow.verify(id);
        assertEquals("VERIFIED", result.getPhase());
        assertEquals("123", result.getVideoId());
        assertEquals(Long.valueOf(0), result.getViews());
        assertThrows(ServiceException.class, () -> flow.verify(id));
    }

    @Test
    void ordinaryCallbackIsIndependent() {
        TkTiktokAuthController callback = new TkTiktokAuthController();
        TkTiktokAuthService normal = mock(TkTiktokAuthService.class);
        ReflectionTestUtils.setField(callback, "authService", normal);
        when(normal.handleCallback("code", "normal", null, null)).thenReturn(TkTiktokAuthCallbackResult.of(true, "ok"));
        assertTrue(callback.callback("code", "normal", null, null).contains("TK_TIKTOK_AUTH_RESULT"));
    }
}
