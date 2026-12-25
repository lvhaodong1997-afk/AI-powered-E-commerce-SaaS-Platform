package cn.iocoder.yudao.module.tk.service.channel;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialPublishDetailDO;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialAccountMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialAuthSessionMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialPublishDetailMapper;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.social.auth.TkSocialTokenCipher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Collections;

import static cn.iocoder.yudao.module.tk.service.channel.TkChannelHttp.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TkYouTubeSubscriberTest {
    private final TkChannelHttp http = mock(TkChannelHttp.class);
    private final TkYouTubeSubscriberClient google = new TkYouTubeSubscriberClient(http);
    private final TkSocialAccountDO account = new TkSocialAccountDO();
    private final TkSocialAccountMapper mapper = mock(TkSocialAccountMapper.class);
    private final TkChannelAccountService auth = mock(TkChannelAccountService.class);
    private final TkSocialPublishDetailMapper records = mock(TkSocialPublishDetailMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> cache = mock(ValueOperations.class);
    private final TkYouTubeSubscriberService service = new TkYouTubeSubscriberService(auth, mapper, records, google, redis);
    private final ObjectNode channels = JSON.createObjectNode();
    private final ObjectNode profile = channels.putArray("items").addObject().put("id", "UC_1");
    private final ObjectNode stats = profile.putObject("statistics").put("subscriberCount", "12300").put("videoCount", "0");

    @BeforeEach void setup() {
        account.setId(4L); account.setTenantId(1L); account.setCompanyId(2L); account.setCreator("3");
        account.setPlatform("youtube"); account.setStatus("AUTHORIZED"); account.setExternalAccountId("UC_1");
        when(auth.ready("youtube")).thenReturn(true);
        when(auth.owned("youtube", 4L)).thenReturn(account);
        when(auth.statisticsToken(account)).thenAnswer(call -> {
            assertEquals(1L, TenantContextHolder.getTenantId()); assertFalse(TenantContextHolder.isIgnore());
            return "access";
        });
        when(redis.opsForValue()).thenReturn(cache);
        when(cache.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(http.json(eq("GET"), contains("part=id,statistics&mine=true"), eq("Bearer access"), isNull(), eq(false))).thenReturn(channels);
    }

    @Test void enforcesChannelAndDistinguishesZeroHiddenAndMissing() {
        stats.put("hiddenSubscriberCount", true).put("viewCount", "-1");
        ObjectNode result = google.totals("access", "UC_1");
        assertTrue(result.get("hidden").asBoolean()); assertFalse(result.has("subscriberCount"));
        assertFalse(result.has("viewCount")); assertEquals("0", result.get("videoCount").asText());
        assertThrows(IllegalStateException.class, () -> google.totals("access", "other"));
    }

    @Test void alignsPacificDatesReorderedColumnsAndMissingDays() throws Exception {
        LocalDate end = LocalDate.of(2026, 3, 10);
        ObjectNode report = (ObjectNode) JSON.readTree("{\"columnHeaders\":[{\"name\":\"subscribersLost\"},{\"name\":\"day\"},{\"name\":\"subscribersGained\"}],\"rows\":[[3,\"2026-03-09\",0]]}");
        when(http.json(eq("GET"), contains("startDate=2026-02-09&endDate=2026-03-10"), anyString(), isNull(), eq(false))).thenReturn(report);
        JsonNode days = google.daily("access", "UC_1", null, end).get("days");
        assertEquals(30, days.size()); assertFalse(days.get(29).has("gained"));
        assertEquals(0, days.get(28).get("gained").asInt()); assertEquals(3, days.get(28).get("lost").asInt());
        report.withArray("rows").addArray().add(1).add("2026-03-09").add(2);
        assertThrows(IllegalStateException.class, () -> google.daily("access", "UC_1", null, end));
        report.remove("rows");
        assertEquals("EMPTY", google.daily("access", "UC_1", null, end).get("state").asText());
    }

    @Test void ordinaryGrantCanSyncUnderVisitingAdminWithoutReadingReports() {
        account.setScopes(TkChannelOAuthClient.ANALYTICS + ".invalid");
        TenantUtils.execute(11L, () -> {
            TenantUtils.executeIgnore(() -> {
                ObjectNode result = service.channel(4L, false);
                assertEquals("12300", result.at("/totals/subscriberCount").asText());
                assertEquals("AUTH_REQUIRED", result.at("/report/state").asText());
                assertTrue(TenantContextHolder.isIgnore()); assertEquals(11L, TenantContextHolder.getTenantId());
            });
        });
        verify(cache).set(contains(":1:2:3:4:UC_1:"), argThat((String s) -> !s.contains("access")), eq(Duration.ofHours(6)));
        verify(http, never()).json(any(), contains("youtubeanalytics"), any(), any(), anyBoolean());
    }

    @Test void analyticsFailureDoesNotEraseCurrentTotalsOrChangePublishing() {
        account.setScopes(TkChannelOAuthClient.ANALYTICS);
        when(http.json(eq("GET"), contains("youtubeanalytics"), anyString(), isNull(), eq(false))).thenThrow(TkChannelHttp.failure(403, false));
        ObjectNode result = service.channel(4L, true);
        assertEquals("NOT_PERMITTED", result.at("/report/state").asText());
        assertEquals("12300", result.at("/totals/subscriberCount").asText());
        verify(auth, never()).rejected(any(), any());
    }

    @Test void videoQueryRequiresMatchingSuccessfulRecordAndFiltersByStoredId() throws Exception {
        account.setScopes(TkChannelOAuthClient.ANALYTICS);
        TkSocialPublishDetailDO row = new TkSocialPublishDetailDO(); row.setTenantId(2L); row.setCompanyId(2L); row.setCreator("3");
        row.setPlatform("youtube"); row.setExternalPostId("abcd1234567"); row.setStatus("SUCCESS"); row.setSocialAccountId(4L);
        when(records.selectById(9L)).thenReturn(row);
        assertThrows(RuntimeException.class, () -> service.video(9L, false));
        row.setTenantId(1L); row.setStatus("FAILED");
        assertThrows(RuntimeException.class, () -> service.video(9L, false));
        verifyNoInteractions(http); row.setStatus("SUCCESS");
        when(http.json(eq("GET"), contains("filters=video%3D%3Dabcd1234567"), anyString(), isNull(), eq(false)))
                .thenReturn(JSON.readTree("{\"columnHeaders\":[{\"name\":\"day\"},{\"name\":\"subscribersGained\"},{\"name\":\"subscribersLost\"}]}"));
        ObjectNode video = service.video(9L, false);
        assertEquals("EMPTY", video.at("/report/state").asText());
        assertFalse(video.has("totals")); assertEquals("4", video.path("accountId").asText());
    }

    @Test void cachedReadsAndConcurrentRefreshAvoidGoogleAndRejectRevokedBinding() {
        when(cache.get(anyString())).thenReturn("{\"state\":\"OK\",\"totals\":{\"subscriberCount\":\"6\"}}");
        when(cache.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        assertEquals("6", service.channel(4, false).at("/totals/subscriberCount").asText());
        assertTrue(service.channel(4, true).path("throttled").asBoolean());
        when(auth.owned("youtube", 4L)).thenReturn(account, new TkSocialAccountDO());
        assertFalse(service.channel(4, false).has("totals"));
        verifyNoInteractions(http);
    }

    @Test void scansAuthorizedChannelsEvenWithoutAnOpenPage() {
        when(mapper.youtubeSyncCandidates(0L)).thenReturn(Collections.singletonList(account));
        service.scan();
        verify(cache).set(endsWith(":channel"), contains("12300"), eq(Duration.ofHours(6)));
        verify(auth, never()).owned(any(), any());
    }

    @Test void failedRefreshDoesNotInvalidatePublishingCredentials() {
        TkChannelProperties cfg = mock(TkChannelProperties.class);
        TkSocialTokenCipher cipher = mock(TkSocialTokenCipher.class);
        when(mapper.selectOne(any())).thenReturn(account);
        when(cipher.decrypt(any(), anyString())).thenThrow(new IllegalStateException());
        TkChannelAccountService real = new TkChannelAccountService(cfg, null, mapper, null, null, cipher,
                new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:subscribers", "sa", "")), null, null);
        TenantUtils.execute(1L, () -> {
            assertThrows(RuntimeException.class, () -> real.statisticsToken(account));
            verify(mapper, never()).markReauth(any(), any(), any(), any(), any());
            assertThrows(RuntimeException.class, () -> real.token(account));
            verify(mapper).markReauth(any(), any(), any(), any(), any());
        });
    }

    @Test void analyticsConsentIsOptionalAndPreservesCommentPermission() {
        TkChannelProperties cfg = new TkChannelProperties();
        cfg.getYoutube().setClientId("client"); cfg.getYoutube().setClientSecret("test");
        cfg.getYoutube().setEnabled(true); cfg.getYoutube().setRedirectUri("https://example.test/callback");
        TkDataScopeService scope = mock(TkDataScopeService.class);
        when(scope.getCurrentScope()).thenReturn(new TkUserScope(3L, 1L, "PLATFORM_ADMIN", 2L));
        when(scope.getWritableCompanyId(null)).thenReturn(2L);
        when(mapper.selectById(4L)).thenReturn(account);
        account.setScopes(TkChannelOAuthClient.COMMENTS);
        TkSocialTokenCipher cipher = mock(TkSocialTokenCipher.class);
        TkChannelAccountService real = new TkChannelAccountService(cfg, new TkChannelOAuthClient(http), mapper,
                mock(TkSocialAuthSessionMapper.class), scope, cipher, null, null, null);
        assertFalse(real.redirect("youtube").get("authorizeUrl").contains("yt-analytics"));
        String url = real.authorizeAnalytics(4L).get("authorizeUrl");
        assertTrue(url.contains("yt-analytics.readonly") && url.contains("youtube.force-ssl") && url.contains("youtube.upload"));
        verify(cipher).encrypt(startsWith("analytics:4:"), anyString());
        account.setScopes(TkChannelOAuthClient.ANALYTICS);
        assertTrue(real.authorizeComments(4L).get("authorizeUrl").contains("yt-analytics.readonly"));
        account.setStatus("DELETED");
        assertThrows(IllegalArgumentException.class, () -> real.authorizeAnalytics(4L));
    }
}
