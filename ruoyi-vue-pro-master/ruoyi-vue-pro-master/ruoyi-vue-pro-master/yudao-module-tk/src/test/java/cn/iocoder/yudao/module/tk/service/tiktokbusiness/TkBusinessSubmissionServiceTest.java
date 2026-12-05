package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAccountMapper;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.Owner;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.Task;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TkBusinessSubmissionServiceTest {
    private static final String LINK = "https://www.tiktok.com/t/official/";
    private static final List<String> VIDEO = Collections.singletonList("https://tkpublish.example.com/video.mp4");
    private static final String HISTORICAL = "historical-task", SHARE = "original-share";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final TkTiktokBusinessApiClient api = mock(TkTiktokBusinessApiClient.class);
    private final Owner owner = new Owner("open:client:workspace", 1, 2, 3);
    private JdbcTemplate jdbc;
    private TkBusinessSubmissionService service;

    @BeforeEach
    void setup() {
        jdbc = new JdbcTemplate(new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE tk_business_submission (id VARCHAR(48) PRIMARY KEY, owner_key VARCHAR(190),"
                + " request_key VARCHAR(128), request_hash CHAR(64), tenant_id BIGINT, company_id BIGINT, account_id BIGINT,"
                + " kind VARCHAR(24), state VARCHAR(24), share_id VARCHAR(256), join_status VARCHAR(24),"
                + " publish_status VARCHAR(48), post_ids VARCHAR(2000), error_message VARCHAR(256), last_poll TIMESTAMP,"
                + " post_id_poll_attempts INT NOT NULL DEFAULT 0,"
                + " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, UNIQUE (owner_key,request_key))");
        TkTiktokBusinessAccountMapper accounts = mock(TkTiktokBusinessAccountMapper.class);
        TkTiktokBusinessTokenService tokens = mock(TkTiktokBusinessTokenService.class);
        TkTiktokBusinessAccountDO account = TkTiktokBusinessAccountDO.builder().id(3L).companyId(2L)
                .openId("open-id").authStatus("AUTHORIZED").status(0).scopes("video.publish").build();
        account.setTenantId(1L);
        when(accounts.selectById(3L)).thenReturn(account);
        when(tokens.getValidAccessToken(3L)).thenReturn("test-token");
        service = new TkBusinessSubmissionService(jdbc, null, null, accounts, tokens, api);
    }

    @Test
    void persistedBeforeUpstreamTimeoutThenReplaysWithoutResubmitting() throws Exception {
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(new ObjectMapper().readTree("{\"code\":0}"));
        when(api.publishBrandedVideo(anyString(), anyMap())).thenAnswer(call -> {
            assertEquals("IN_FLIGHT", jdbc.queryForObject("SELECT state FROM tk_business_submission WHERE request_key='key-1'", String.class));
            throw new IllegalStateException("upstream timed out");
        });
        Task first = submit("same text");
        assertEquals("UNKNOWN", first.getState());
        assertEquals("NOT_VERIFIED", first.getWatchNowStatus());
        assertEquals(first.getId(), submit("same text").getId());
        assertEquals(409, assertThrows(TkOpenApiException.class, () -> submit("different text")).getHttpStatus());
        verify(api, times(1)).publishBrandedVideo(anyString(), anyMap());
        assertEquals(404, assertThrows(TkOpenApiException.class,
                () -> service.status(new Owner("open:client:another-workspace", 1, 2, 3), first.getId())).getHttpStatus());
    }

    @Test
    void joinRejectionDoesNotPublish() throws Exception {
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(new ObjectMapper().readTree("{\"code\":1}"));
        Task rejected = submit("text");
        assertEquals("FAILED", rejected.getState());
        assertEquals("JOIN_FAILED", rejected.getJoinStatus());
        verify(api, never()).publishBrandedVideo(anyString(), anyMap());
    }

    @Test
    void historicalCompletedTaskBackfillsConfirmedIdsUsingItsOriginalShare() throws Exception {
        historical(TkBusinessSubmissionService.ATTACH, "PUBLISH_COMPLETE", SHARE, "");
        when(api.getPublishStatus(anyString(), eq("open-id"), eq(SHARE))).thenReturn(JSON.readTree(
                "{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"post_ids\":[\"111\",111,\"invalid\"],"
                        + "\"publicaly_available_post_id\":[222,\"222\"],\"video_id\":\"111\"}}"));

        Task task = service.status(owner, HISTORICAL);
        assertEquals("111,222", task.getPostIds());
        assertEquals("PUBLISH_COMPLETE", task.getState());
        assertEquals("PUBLISH_COMPLETE", task.getPublishStatus());
        assertEquals("JOINED", task.getJoinStatus());
        assertEquals("preserved", task.getError());
        assertEquals(task, service.status(owner, HISTORICAL));
        verify(api).getPublishStatus(anyString(), eq("open-id"), eq(SHARE));
        verifyNoMoreInteractions(api);
    }

    @Test
    void staleConflictingAndUnconfirmedResponsesCannotSupplyIdsOrRegressState() throws Exception {
        historical(TkBusinessSubmissionService.PURE, "PUBLISH_COMPLETE", SHARE, null);
        when(api.getPublishStatus(anyString(), eq("open-id"), eq(SHARE))).thenReturn(
                JSON.readTree("{\"code\":0,\"data\":{\"status\":\"FAILED\",\"video_id\":\"111\"}}"),
                JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"publish_status\":\"PROCESSING\",\"video_id\":\"222\"}}"),
                JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"publish_id\":\"wrong-share\",\"video_id\":\"333\"}}"));
        for (int attempt = 1; attempt <= 3; attempt++) {
            Task task = service.status(owner, HISTORICAL);
            assertEquals("PUBLISH_COMPLETE", task.getState());
            assertEquals("PUBLISH_COMPLETE", task.getPublishStatus());
            assertNull(task.getPostIds());
            assertEquals(attempt, attempts());
            expireThrottle();
        }
        verify(api, times(3)).getPublishStatus(anyString(), eq("open-id"), eq(SHARE));
        verifyNoMoreInteractions(api);
    }

    @Test
    void threeAttemptsSwitchToHourlyChecksWithoutExhaustingBackfill() throws Exception {
        historical(TkBusinessSubmissionService.PURE, "PUBLISH_COMPLETE", SHARE, null);
        when(api.getPublishStatus(anyString(), eq("open-id"), eq(SHARE)))
                .thenReturn(JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\"}}"))
                .thenReturn(JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\"}}"))
                .thenReturn(JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\"}}"))
                .thenReturn(JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\"}}"))
                .thenReturn(JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"video_id\":\"555\"}}"));
        for (int attempt = 1; attempt <= 3; attempt++) {
            expireThrottle();
            assertNull(service.status(owner, HISTORICAL).getPostIds());
            assertEquals(attempt, attempts());
        }

        jdbc.update("UPDATE tk_business_submission SET last_poll=TIMESTAMPADD(MINUTE,-5,NOW()) WHERE id=?", HISTORICAL);
        assertNull(service.status(owner, HISTORICAL).getPostIds());
        verify(api, times(3)).getPublishStatus(anyString(), eq("open-id"), eq(SHARE));
        expireThrottle();
        assertNull(service.status(owner, HISTORICAL).getPostIds());
        assertNull(service.status(owner, HISTORICAL).getPostIds());
        verify(api, times(4)).getPublishStatus(anyString(), eq("open-id"), eq(SHARE));
        expireThrottle();
        assertEquals("555", service.status(owner, HISTORICAL).getPostIds());
        assertEquals(3, attempts());
        verify(api, times(5)).getPublishStatus(anyString(), eq("open-id"), eq(SHARE));
        verifyNoMoreInteractions(api);
    }

    @Test
    void saturatedAttemptUsesPollTimeToRejectAStaleResponse() throws Exception {
        historical(TkBusinessSubmissionService.PURE, "PUBLISH_COMPLETE", SHARE, null);
        jdbc.update("UPDATE tk_business_submission SET post_id_poll_attempts=3 WHERE id=?", HISTORICAL);
        when(api.getPublishStatus(anyString(), eq("open-id"), eq(SHARE))).thenAnswer(call -> {
            // Simulate a later claim after the hourly cooldown, with the counter already saturated.
            jdbc.update("UPDATE tk_business_submission SET last_poll=TIMESTAMPADD(HOUR,1,last_poll) WHERE id=?", HISTORICAL);
            return JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"video_id\":\"111\"}}");
        });

        assertNull(service.status(owner, HISTORICAL).getPostIds());
        assertEquals(3, attempts());
        verify(api).getPublishStatus(anyString(), eq("open-id"), eq(SHARE));
        verifyNoMoreInteractions(api);
    }

    @Test
    void providerFailureAndEmptyIdsConsumeAttemptsButAreThrottled() throws Exception {
        historical(TkBusinessSubmissionService.PURE, "PUBLISH_COMPLETE", SHARE, "");
        when(api.getPublishStatus(anyString(), eq("open-id"), eq(SHARE)))
                .thenThrow(new IllegalStateException("test network failure"))
                .thenReturn(JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"post_ids\":[]}}"));

        assertEquals("PUBLISH_COMPLETE", service.status(owner, HISTORICAL).getState());
        assertEquals("", service.status(owner, HISTORICAL).getPostIds());
        assertEquals(1, attempts());
        expireThrottle();
        assertEquals("", service.status(owner, HISTORICAL).getPostIds());
        assertEquals(2, attempts());
        verify(api, times(2)).getPublishStatus(anyString(), eq("open-id"), eq(SHARE));
        verifyNoMoreInteractions(api);
    }

    @Test
    void statusRequiresExplicitProviderSuccessBeforeAcceptingIds() throws Exception {
        historical(TkBusinessSubmissionService.PURE, "PUBLISH_COMPLETE", SHARE, null);
        when(api.getPublishStatus(anyString(), eq("open-id"), eq(SHARE))).thenReturn(
                JSON.readTree("{\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"video_id\":\"111\"}}"),
                JSON.readTree("{\"code\":\"1\",\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"video_id\":\"222\"}}"),
                JSON.readTree("{\"code\":0,\"data\":{\"publish_status\":\"PUBLISH_COMPLETE\",\"share_id\":\"original-share\","
                        + "\"publicly_available_post_id\":\"333\"}}"));

        assertNull(service.status(owner, HISTORICAL).getPostIds());
        expireThrottle();
        assertNull(service.status(owner, HISTORICAL).getPostIds());
        expireThrottle();
        assertEquals("333", service.status(owner, HISTORICAL).getPostIds());
        verify(api, times(3)).getPublishStatus(anyString(), eq("open-id"), eq(SHARE));
        verifyNoMoreInteractions(api);
    }

    @Test
    void aLateResponseCannotWriteAfterANewerAttemptHasClaimedTheTask() throws Exception {
        historical(TkBusinessSubmissionService.PURE, "PUBLISH_COMPLETE", SHARE, null);
        AtomicReference<Task> newer = new AtomicReference<>();
        when(api.getPublishStatus(anyString(), eq("open-id"), eq(SHARE))).thenAnswer(call -> {
            expireThrottle();
            newer.set(service.status(owner, HISTORICAL));
            return JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\",\"video_id\":\"111\"}}");
        }).thenReturn(JSON.readTree("{\"code\":0,\"data\":{\"status\":\"PUBLISH_COMPLETE\"}}"));

        assertNull(service.status(owner, HISTORICAL).getPostIds());
        assertNotNull(newer.get());
        assertEquals("PUBLISH_COMPLETE", newer.get().getState());
        assertEquals(2, attempts());
    }

    @Test
    void skipsUnownedOrIneligibleHistoricalTasks() {
        historical(TkBusinessSubmissionService.PURE, "PUBLISH_COMPLETE", SHARE, "111");
        assertEquals(404, assertThrows(TkOpenApiException.class, () -> service.status(
                new Owner("open:client:other-workspace", 1, 2, 3), HISTORICAL)).getHttpStatus());
        assertEquals("111", service.status(owner, HISTORICAL).getPostIds());
        jdbc.update("UPDATE tk_business_submission SET post_ids=NULL,share_id='' WHERE id=?", HISTORICAL);
        assertNull(service.status(owner, HISTORICAL).getPostIds());
        jdbc.update("UPDATE tk_business_submission SET share_id=?,kind='LINK_EXISTING' WHERE id=?", SHARE, HISTORICAL);
        assertNull(service.status(owner, HISTORICAL).getPostIds());
        jdbc.update("UPDATE tk_business_submission SET kind='PUBLISH',state='FAILED' WHERE id=?", HISTORICAL);
        assertEquals("FAILED", service.status(owner, HISTORICAL).getState());
        jdbc.update("UPDATE tk_business_submission SET state='PUBLISH_COMPLETE',publish_status='FAILED' WHERE id=?", HISTORICAL);
        assertEquals("FAILED", service.status(owner, HISTORICAL).getPublishStatus());
        assertEquals(0, attempts());
        verifyNoInteractions(api);
    }

    private void historical(String kind, String state, String share, String posts) {
        jdbc.update("INSERT INTO tk_business_submission (id,owner_key,request_key,tenant_id,company_id,account_id,"
                        + " kind,state,share_id,post_ids,join_status,publish_status,error_message,created_at)"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,'JOINED','PUBLISH_COMPLETE','preserved','2025-01-01 00:00:00')",
                HISTORICAL, owner.key, "historical-key", owner.tenant, owner.company, owner.account, kind, state, share, posts);
    }

    private int attempts() {
        return jdbc.queryForObject("SELECT post_id_poll_attempts FROM tk_business_submission WHERE id=?", Integer.class, HISTORICAL);
    }

    private void expireThrottle() {
        jdbc.update("UPDATE tk_business_submission SET last_poll=TIMESTAMP '2025-01-01 00:00:00' WHERE id=?", HISTORICAL);
    }

    private Task submit(String text) {
        return service.submit(owner, "key-1", TkBusinessSubmissionService.ATTACH, Collections.singletonList(text),
                () -> VIDEO, LINK, text, null, "VIDEO");
    }
}
