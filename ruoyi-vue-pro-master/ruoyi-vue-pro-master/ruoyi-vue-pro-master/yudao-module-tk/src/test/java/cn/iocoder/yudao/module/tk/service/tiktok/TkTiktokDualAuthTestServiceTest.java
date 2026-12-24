package cn.iocoder.yudao.module.tk.service.tiktok;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.TkTiktokAuthController;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.TkTiktokDualTestController;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokDualAuthTestService.Status;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Clock;
import java.util.Collections;
import java.util.List;

import static cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokDualAuthTestService.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TkTiktokDualAuthTestServiceTest {
    private static final String CALLBACK = "https://test.example/admin-api/tk/tiktok-auth/callback";
    private static final String B_SCOPES = "user.info.basic,video.publish,video.upload";
    private static final String A_SCOPES = "user.info.basic,video.list";
    private final TkTiktokApiClient a = mock(TkTiktokApiClient.class);
    private final TkTiktokApiClient b = mock(TkTiktokApiClient.class);
    private final TkDataScopeService scopes = mock(TkDataScopeService.class);
    private final TkTiktokTokenCipher cipher = mock(TkTiktokTokenCipher.class);
    private final Clock clock = mock(Clock.class);
    private final TkTiktokDualAuthTestService flow = new TkTiktokDualAuthTestService(a, cipher, scopes, 12, 19, 55, clock);
    private final MockMultipartFile file = new MockMultipartFile("file", "example.mp4", "video/mp4",
            new byte[] {0, 0, 0, 12, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'});

    @BeforeEach
    void setup() {
        when(clock.millis()).thenReturn(100000L);
        when(scopes.getCurrentScope()).thenReturn(new TkUserScope(19L, 12L, "TENANT_ADMIN", 5L));
        when(a.forChannel("B")).thenReturn(b);
        config(a, "app-a", A_SCOPES);
        config(b, "app-b", B_SCOPES);
    }

    private void config(TkTiktokApiClient client, String key, String granted) {
        when(client.isConfigured()).thenReturn(true);
        when(client.getClientKey()).thenReturn(key);
        when(client.getRedirectUri()).thenReturn(CALLBACK);
        ObjectNode data = (ObjectNode) JsonUtils.parseTree("{}");
        data.put("open_id", key).put("access_token", "token-" + key).put("scope", granted);
        when(client.exchangeCode(key, CALLBACK, null)).thenReturn(data);
        when(client.queryBasicIdentity("token-" + key)).thenReturn(TkTiktokApiClient.parseUserInfo(JsonUtils.parseTree(
                "{\"error\":{\"code\":\"ok\"},\"data\":{\"user\":{\"display_name\":\"Same nickname\",\"open_id\":\"" + key + "\"}}}")));
        when(cipher.encrypt("token-" + key)).thenReturn("encrypted-" + key);
        when(cipher.decrypt("encrypted-" + key)).thenReturn("token-" + key);
    }

    private String field(String url, String field) {
        return UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst(field);
    }

    private String begin(Status run) {
        return flow.begin(URI.create(run.getQrUrl()).getFragment(), "browser");
    }

    private String first(Status run) {
        String url = begin(run);
        assertEquals("app-b", field(url, "client_key"));
        assertEquals(B_SCOPES, field(url, "scope"));
        assertNull(begin(run));
        String state = field(url, "state");
        assertEquals(INVALID, flow.callback(state, "other", "app-b", null).getOutcome());
        TkTiktokDualAuthTestService.Step step = flow.callback(state, "browser", "app-b", null);
        assertEquals(NEXT, step.getOutcome());
        assertEquals(INVALID, flow.callback(state, "browser", "app-b", null).getOutcome());
        assertEquals("app-a", field(step.getRedirect(), "client_key"));
        assertEquals(A_SCOPES, field(step.getRedirect(), "scope"));
        String next = field(step.getRedirect(), "state");
        assertNotEquals(state, next);
        return next;
    }

    private String ready() {
        Status run = flow.start();
        String state = first(run);
        assertEquals(COMPLETE, flow.callback(state, "browser", "app-a", null).getOutcome());
        assertEquals(INVALID, flow.callback(state, "browser", "app-a", null).getOutcome());
        Status status = flow.status(run.getId());
        assertTrue(status.isPublisherGranted() && status.isStatsGranted());
        assertEquals("READY", status.getPhase());
        assertNull(status.getQrUrl());
        String json = JsonUtils.toJsonString(status);
        assertTrue(JsonUtils.parseTree(json).path("publisherGranted").asBoolean());
        assertEquals("Same nickname", JsonUtils.parseTree(json).path("statsName").asText());
        assertFalse(json.contains("token-") || json.contains("encrypted-") || json.contains(state));
        return run.getId();
    }

    private String sent() {
        String id = ready();
        when(b.initVideoPost(eq("token-app-b"), eq("UPLOAD_TO_INBOX"), anyMap()))
                .thenReturn(new TkTiktokApiClient.PublishResult(true, "test-post", "https://upload.example/test", null, null));
        assertEquals("PENDING", flow.draft(id, file, true).getPhase());
        assertThrows(ServiceException.class, () -> flow.draft(id, file, true));
        verify(b).uploadVideoChunks(eq("https://upload.example/test"), any(byte[].class), eq(12), eq(1));
        verify(a, never()).initVideoPost(anyString(), anyString(), anyMap());
        return id;
    }

    @Test
    void disabledByDefaultAndIsolatedByTenantAndUser() {
        assertFalse(new TkTiktokDualAuthTestService(a, cipher, scopes, 0, 0, 0).available());
        assertFalse(new TkTiktokDualAuthTestService(a, cipher, scopes, 12, 19, 0).available());
        Status run = flow.start();
        when(scopes.getCurrentScope()).thenReturn(new TkUserScope(19L, 99L, "TENANT_ADMIN", 5L));
        assertFalse(flow.available());
        assertThrows(ServiceException.class, () -> flow.status(run.getId()));
        assertThrows(ServiceException.class, () -> flow.draft(run.getId(), file, true));
        when(scopes.getCurrentScope()).thenReturn(new TkUserScope(20L, 12L, "TENANT_ADMIN", 5L));
        assertThrows(ServiceException.class, flow::start);
        assertThrows(ServiceException.class, () -> flow.close(run.getId()));
        assertThrows(ServiceException.class, () -> flow.verify(run.getId()));
    }

    @Test
    void designatedUserLosesAccessAfterDemotionOrPlatformSwitch() {
        String id = flow.start().getId();
        for (String level : new String[] {"TENANT_USER", "PLATFORM_ADMIN"}) {
            when(scopes.getCurrentScope()).thenReturn(new TkUserScope(19L, 12L, level, 5L));
            assertFalse(flow.available());
            assertThrows(ServiceException.class, () -> flow.status(id));
            assertThrows(ServiceException.class, flow::start);
        }
    }

    private <T> T fromAppConfig(T value) {
        assertEquals(55L, TenantContextHolder.getTenantId());
        assertFalse(TenantContextHolder.isIgnore());
        return value;
    }

    @Test
    void appConfigIsSeparateFromOperatorDuringAuthorizationDraftAndLookup() {
        when(a.getRedirectUri()).thenAnswer(i -> fromAppConfig(CALLBACK));
        when(a.isConfigured()).thenAnswer(i -> fromAppConfig(true));
        when(a.getClientKey()).thenAnswer(i -> fromAppConfig("app-a"));
        ObjectNode grant = (ObjectNode) JsonUtils.parseTree("{}");
        grant.put("open_id", "app-a").put("access_token", "token-app-a").put("scope", A_SCOPES);
        when(a.exchangeCode("app-a", CALLBACK, null)).thenAnswer(i -> fromAppConfig(grant));
        when(cipher.encrypt(anyString())).thenAnswer(i -> fromAppConfig(i.<String>getArgument(0).replace("token-", "encrypted-")));
        when(cipher.decrypt(anyString())).thenAnswer(i -> fromAppConfig(i.<String>getArgument(0).replace("encrypted-", "token-")));
        TenantUtils.execute(12L, () -> {
            String id = sent();
            List<String> ids = Collections.singletonList("123");
            when(b.fetchPostStatusOnce("token-app-b", "test-post")).thenReturn(
                    new TkTiktokApiClient.PostStatusResult(true, "PUBLISH_COMPLETE", null, null, ids));
            when(a.queryVideoShareUrl("token-app-a", ids)).thenAnswer(i -> {
                assertEquals(12L, TenantContextHolder.getTenantId());
                return video("{\"id\":\"123\",\"view_count\":1}");
            });
            assertEquals("VERIFIED", flow.verify(id).getPhase());
            assertEquals(12L, TenantContextHolder.getTenantId());
        });
    }

    @Test
    void rejectsDifferentCallbackAndReplacedSession() {
        Status old = flow.start();
        Status next = flow.start();
        flow.close(old.getId());
        assertNull(begin(old));
        assertNotNull(begin(next));
        when(b.getRedirectUri()).thenReturn("https://other.example/redirect");
        assertThrows(ServiceException.class, flow::start);
    }

    @Test
    void scopesMustBeExplicitAndCannotFallBackToDefaults() {
        Status r = flow.start();
        String second = first(r);
        config(a, "app-a", "user.info.basic");
        assertEquals(FAILED, flow.callback(second, "browser", "app-a", null).getOutcome());
        assertTrue(flow.status(r.getId()).getNote().contains("video.list"));
        assertThrows(ServiceException.class, () -> flow.draft(r.getId(), file, true));
    }

    @Test
    void declineAndExpiredCallbacksDoNotExchangeCodes() {
        Status run = flow.start();
        String second = first(run);
        assertEquals(DECLINED, flow.callback(second, "browser", null, "access_denied").getOutcome());
        assertFalse(flow.status(run.getId()).isStatsGranted());
        assertEquals(INVALID, flow.callback(second, "browser", "app-a", null).getOutcome());
        verify(a, never()).exchangeCode(anyString(), anyString(), any());
        Status other = flow.start();
        String state = field(begin(other), "state");
        when(clock.millis()).thenReturn(2000000L);
        assertEquals(INVALID, flow.callback(state, "browser", "app-b", null).getOutcome());
        assertNull(flow.status(other.getId()));
        flow.expire();
        verify(b, times(1)).exchangeCode(anyString(), anyString(), any());
    }

    @Test
    void sendingRequiresExplicitConfirmationAndValidFile() {
        String id = ready();
        assertThrows(ServiceException.class, () -> flow.draft(id, file, false));
        assertThrows(ServiceException.class, () -> flow.draft(id, new MockMultipartFile("x", new byte[12]), true));
        assertThrows(ServiceException.class, () -> flow.verify(id));
        verify(b, never()).initVideoPost(anyString(), anyString(), anyMap());
        flow.close(id);
        assertNull(flow.status(id));
    }

    @Test
    void noPublicVideoDoesNotQueryAOrInferMismatch() {
        String id = sent();
        when(b.fetchPostStatusOnce("token-app-b", "test-post")).thenReturn(
                new TkTiktokApiClient.PostStatusResult(true, "PUBLISH_COMPLETE", null, null));
        assertEquals("PENDING", flow.verify(id).getPhase());
        verify(a, never()).queryVideoShareUrl(anyString(), anyList());
        assertThrows(ServiceException.class, () -> flow.verify(id));
    }

    private TkTiktokApiClient.VideoQueryResult video(String json) {
        return TkTiktokApiClient.parseVideoQueryResult(JsonUtils.parseTree(
                "{\"error\":{\"code\":\"ok\"},\"data\":{\"videos\":[" + json + "]}}"));
    }

    @Test
    void matchesExactPublicVideoAndDistinguishesZeroFromMissingViews() {
        String id = sent();
        List<String> ids = Collections.singletonList("123");
        when(b.fetchPostStatusOnce("token-app-b", "test-post")).thenReturn(
                new TkTiktokApiClient.PostStatusResult(true, "PUBLISH_COMPLETE", null, null, ids));
        when(a.queryVideoShareUrl("token-app-a", ids)).thenReturn(video("{\"id\":\"999\",\"view_count\":123}"),
                video("{\"id\":\"123\"}"), video("{\"id\":\"123\",\"view_count\":0}"));
        assertEquals("PENDING", flow.verify(id).getPhase());
        when(clock.millis()).thenReturn(111000L);
        assertNull(flow.verify(id).getViews());
        when(clock.millis()).thenReturn(122000L);
        Status result = flow.verify(id);
        assertEquals("VERIFIED", result.getPhase());
        assertEquals("123", result.getVideoId());
        assertEquals(Long.valueOf(0), result.getViews());
        assertThrows(ServiceException.class, () -> flow.verify(id));
    }

    @Test
    void mobileFlowUsesSameCookieAndDoesNotInterceptOrdinaryCallbacks() {
        TkTiktokDualTestController pc = new TkTiktokDualTestController();
        ReflectionTestUtils.setField(pc, "service", flow);
        TkTiktokAuthController callback = new TkTiktokAuthController();
        TkTiktokAuthService normal = mock(TkTiktokAuthService.class);
        ReflectionTestUtils.setField(callback, "dualTest", flow);
        ReflectionTestUtils.setField(callback, "authService", normal);
        Status r = pc.start(new MockHttpServletResponse()).getData();
        MockHttpServletResponse first = new MockHttpServletResponse();
        assertTrue(pc.phone(new MockHttpServletResponse()).contains("location.hash"));
        pc.begin(URI.create(r.getQrUrl()).getFragment(), first);
        assertEquals(303, first.getStatus());
        String cookie = first.getHeader("Set-Cookie");
        assertTrue(cookie.contains("Secure") && cookie.contains("HttpOnly") && cookie.contains("SameSite=Lax"));
        String browser = cookie.split(";")[0].split("=")[1];
        MockHttpServletResponse second = new MockHttpServletResponse();
        callback.callback("app-b", field(first.getHeader("Location"), "state"), null, null, browser, second);
        assertEquals(303, second.getStatus());
        MockHttpServletResponse last = new MockHttpServletResponse();
        String page = callback.callback("app-a", field(second.getHeader("Location"), "state"), null, null, browser, last);
        assertTrue(page.contains("两次授权已完成"));
        assertTrue(last.getHeader("Set-Cookie").contains("Max-Age=0"));
        verifyNoInteractions(normal);
        when(normal.handleCallback("code", "normal", null, null)).thenReturn(TkTiktokAuthCallbackResult.of(true, "ok"));
        assertTrue(callback.callback("code", "normal", null, null, null, new MockHttpServletResponse()).contains("TK_TIKTOK_AUTH_RESULT"));
    }
}
