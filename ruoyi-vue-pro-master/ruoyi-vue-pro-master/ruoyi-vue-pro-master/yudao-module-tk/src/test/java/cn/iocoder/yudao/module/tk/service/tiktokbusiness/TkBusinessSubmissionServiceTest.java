package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAccountMapper;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.AdminRequest;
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
    private final Owner admin = new Owner("admin:1:2", 1, 2, 3);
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
                + " tto_campaign_id VARCHAR(32), tto_invite_hash VARCHAR(64), tto_association_status VARCHAR(24),"
                + " tto_anchor_status VARCHAR(24), tto_verified_at TIMESTAMP,"
                + " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, UNIQUE (owner_key,request_key))");
        jdbc.execute("CREATE TABLE tk_tiktok_one_campaign_join (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + " tenant_id BIGINT, company_id BIGINT, business_account_id BIGINT, open_id VARCHAR_IGNORECASE(128),"
                + " official_invite_link VARCHAR_IGNORECASE(1024), join_status VARCHAR(32), tiktok_request_id VARCHAR(128),"
                + " fail_reason VARCHAR(1024), create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,"
                + " joined_time TIMESTAMP, creator VARCHAR(64) DEFAULT '', deleted BOOLEAN DEFAULT FALSE)");
        TkTiktokBusinessAccountMapper accounts = mock(TkTiktokBusinessAccountMapper.class);
        TkTiktokBusinessTokenService tokens = mock(TkTiktokBusinessTokenService.class);
        TkTiktokBusinessAccountDO account = TkTiktokBusinessAccountDO.builder().id(3L).companyId(2L)
                .openId("open-id").authStatus("AUTHORIZED").status(0).scopes("video.publish").build();
        account.setTenantId(1L);
        when(accounts.selectById(3L)).thenReturn(account);
        when(tokens.getValidAccessToken(3L)).thenReturn("test-token");
        TkTiktokBusinessCenterServiceImpl center = mock(TkTiktokBusinessCenterServiceImpl.class);
        when(center.resolveAttachmentVideo(null, VIDEO.get(0), 1L, 2L)).thenReturn(VIDEO.get(0));
        service = new TkBusinessSubmissionService(jdbc, center, mock(TkDataScopeService.class), accounts, tokens, api,
                new TkTiktokOneJoinedCampaigns(jdbc));
    }

    @Test
    void relayAccountIsNotAvailableToAdminHistory() {
        TkTiktokBusinessAccountMapper accounts = mock(TkTiktokBusinessAccountMapper.class);
        TkTiktokBusinessAccountDO relay = TkTiktokBusinessAccountDO.builder().id(12L).companyId(-6L).build();
        relay.setTenantId(-6L);
        when(accounts.selectById(12L)).thenReturn(relay);
        TkBusinessSubmissionService adminService = new TkBusinessSubmissionService(jdbc, null,
                mock(cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService.class), accounts, null, api,
                new TkTiktokOneJoinedCampaigns(jdbc));

        assertEquals(404, assertThrows(TkOpenApiException.class, () -> adminService.listAdmin(12L)).getHttpStatus());
        verifyNoInteractions(api);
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
    void confirmedAdminJoinSkipsRepeatedJoinAndRetainsInviteInPublishRequest() throws Exception {
        joined(1, 2, 3, "open-id", LINK);
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":1,\"message\":\"Reason: [HasOngoingCollabs].\"}"));
        when(api.publishBrandedVideo(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":0,\"data\":{\"share_id\":\"new-share\"}}"));

        Task task = submit(admin, "key-1", LINK);

        assertEquals("PROCESSING", task.getState());
        assertEquals("JOINED", task.getJoinStatus());
        assertEquals(task.getId(), submit(admin, "key-1", LINK).getId());
        verify(api, never()).joinCreatorCampaign(anyString(), anyMap());
        verify(api).publishBrandedVideo(eq("test-token"), argThat(body ->
                LINK.equals(((java.util.Map<?, ?>) body.get("post_info")).get("tto_invite_link"))));
    }

    @Test
    void adminAttachPersistsSafeProviderDetailsWithoutLeakingRequestValues() {
        joined(1, 2, 3, "open-id", LINK);
        String requestId = "2026120721344089ABCDEF0123456789AB";
        when(api.publishBrandedVideo(anyString(), anyMap())).thenReturn(JSON.createObjectNode()
                .put("code", 40002).put("request_id", requestId)
                .put("message", "post_info.tto_invite_link: Invalid value " + LINK + " token=test-token\nsecond line"));

        Task task = submit(admin, "key-1", LINK);

        assertEquals("FAILED", task.getState());
        assertEquals("JOINED", task.getJoinStatus());
        assertEquals("TikTok rejected the request (40002): post_info.tto_invite_link: invalid value; request_id="
                + requestId, task.getError());
        assertEquals(task.getError(), jdbc.queryForObject(
                "SELECT error_message FROM tk_business_submission WHERE id=?", String.class, task.getId()));
        assertEquals(task, submit(admin, "key-1", LINK));
        verify(api, never()).joinCreatorCampaign(anyString(), anyMap());
        verify(api).publishBrandedVideo(anyString(), anyMap());
    }

    @Test
    void unknownDiagnosticAndNonAdminResponseDoNotExposeProviderDetails() throws Exception {
        joined(1, 2, 3, "open-id", LINK);
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(JSON.readTree("{\"code\":0}"));
        when(api.publishBrandedVideo(anyString(), anyMap())).thenReturn(JSON.createObjectNode()
                .put("code", 40002).put("request_id", "test-token").put("message", "Unrecognized error: " + LINK),
                JSON.createObjectNode().put("code", 40002).put("request_id", "2026120721344089ABCDEF0123456789AB")
                        .put("message", "post_info.is_brand_organic: Missing data for required field."));

        assertEquals("TikTok rejected the request (40002)", submit(admin, "key-1", LINK).getError());
        assertEquals("TikTok rejected the request (40002): post_info.is_brand_organic: missing data for required field; request_id="
                + "2026120721344089ABCDEF0123456789AB", submit(owner, "key-2", LINK).getError());
    }

    @Test
    void onlyTheExactAdminAccountAndInviteCanReuseAJoin() throws Exception {
        joined(2, 2, 3, "open-id", LINK);
        joined(1, 4, 3, "open-id", LINK);
        joined(1, 2, 4, "open-id", LINK);
        joined(1, 2, 3, "OPEN-ID", LINK);
        joined(1, 2, 3, "open-id", LINK.replace("official", "Official"));
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":1,\"message\":\"Reason: [HasOngoingCollabs].\"}"));

        assertEquals("JOIN_FAILED", submit(admin, "key-1", LINK).getJoinStatus());
        joined(1, 2, 3, "open-id", LINK);
        assertEquals("JOIN_FAILED", submit(owner, "key-2", LINK).getJoinStatus());
        verify(api, times(2)).joinCreatorCampaign(anyString(), anyMap());
        verify(api, never()).publishBrandedVideo(anyString(), anyMap());
    }

    @Test
    void successfulAdminJoinIsPersistedAndUsedForTheNextVideo() throws Exception {
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":0,\"request_id\":\"join-ref\"}"));
        when(api.publishBrandedVideo(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":0,\"data\":{\"share_id\":\"new-share\"}}"));

        assertEquals("PROCESSING", submit(admin, "key-1", LINK).getState());
        assertEquals("PROCESSING", submit(admin, "key-2", LINK).getState());
        assertEquals("join-ref", jdbc.queryForObject("SELECT tiktok_request_id FROM tk_tiktok_one_campaign_join", String.class));
        verify(api).joinCreatorCampaign(anyString(), anyMap());
        verify(api, times(2)).publishBrandedVideo(anyString(), anyMap());
    }

    @Test
    void ambiguousLegacyJoinDoesNotAuthorizeAdminPublish() throws Exception {
        joined(1, 2, 3, "open-id", LINK);
        jdbc.update("UPDATE tk_tiktok_one_campaign_join SET join_status='JOINED'");
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":1,\"message\":\"Creator already joined another campaign\"}"));

        assertEquals("JOIN_FAILED", submit(admin, "key-1", LINK).getJoinStatus());
        verify(api).joinCreatorCampaign(anyString(), anyMap());
        verify(api, never()).publishBrandedVideo(anyString(), anyMap());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM tk_tiktok_one_campaign_join WHERE join_status='JOINED_CONFIRMED'", Integer.class));
    }

    @Test
    void savedInvitePublishRequiresPriorJoinAndIgnoresClientLink() throws Exception {
        AdminRequest request = new AdminRequest();
        request.setBusinessAccountId(3L);
        request.setOfficialInviteLink("https://www.tiktok.com/t/ClientValue/");
        request.setVideoUrl(VIDEO.get(0));
        request.setIdempotencyKey("saved-invite");
        assertThrows(TkOpenApiException.class, () -> service.submitAdmin(request, LINK));
        verifyNoInteractions(api);

        joined(1, 2, 3, "open-id", LINK + "#linkSource=DirectLink");
        when(api.publishBrandedVideo(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":0,\"data\":{\"share_id\":\"new-share\"}}"));
        assertEquals("PROCESSING", service.submitAdmin(request, LINK).getState());
        verify(api).publishBrandedVideo(anyString(), argThat(body ->
                LINK.equals(((java.util.Map<?, ?>) body.get("post_info")).get("tto_invite_link"))));
        verify(api, never()).joinCreatorCampaign(anyString(), anyMap());
    }

    private void joined(long tenant, long company, long account, String openId, String invite) {
        jdbc.update("INSERT INTO tk_tiktok_one_campaign_join (tenant_id,company_id,business_account_id,open_id,"
                        + "official_invite_link,join_status,joined_time) VALUES (?,?,?,?,?,'JOINED_CONFIRMED',CURRENT_TIMESTAMP)",
                tenant, company, account, openId, invite);
    }

    private void officialJoined(long tenant, long company, long account, String openId, String invite) {
        jdbc.update("INSERT INTO tk_tiktok_one_campaign_join (tenant_id,company_id,business_account_id,open_id,"
                        + "official_invite_link,join_status,tiktok_request_id,creator,joined_time)"
                        + " VALUES (?,?,?,?,?,'JOINED_CONFIRMED','official-req','tto:official-join',CURRENT_TIMESTAMP)",
                tenant, company, account, openId, invite);
    }

    private void manualJoined(long tenant, long company, long account, String openId, String invite) {
        jdbc.update("INSERT INTO tk_tiktok_one_campaign_join (tenant_id,company_id,business_account_id,open_id,"
                        + "official_invite_link,join_status,creator,joined_time)"
                        + " VALUES (?,?,?,?,?,'JOINED_CONFIRMED','manual:user-reported-joined',CURRENT_TIMESTAMP)",
                tenant, company, account, openId, invite);
    }

    @Test
    void externalOfficialJoinSkipsJoinAndPublishesOnce() throws Exception {
        officialJoined(1, 2, 3, "open-id", LINK);
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":1,\"message\":\"Reason: [HasOngoingCollabs].\"}"));
        when(api.publishBrandedVideo(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":0,\"data\":{\"share_id\":\"new-share\"}}"));

        Task task = submit(owner, "ext-official-1", LINK);

        assertEquals("PROCESSING", task.getState());
        assertEquals("JOINED", task.getJoinStatus());
        assertEquals(task.getId(), submit(owner, "ext-official-1", LINK).getId());
        verify(api, never()).joinCreatorCampaign(anyString(), anyMap());
        verify(api, times(1)).publishBrandedVideo(anyString(), anyMap());
    }

    @Test
    void externalManualJoinIsNotOfficialEvidenceAndStillJoins() throws Exception {
        manualJoined(1, 2, 3, "open-id", LINK);
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":0,\"request_id\":\"join-ref\"}"));
        when(api.publishBrandedVideo(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":0,\"data\":{\"share_id\":\"new-share\"}}"));

        assertEquals("PROCESSING", submit(owner, "ext-manual-1", LINK).getState());
        verify(api).joinCreatorCampaign(anyString(), anyMap());
        verify(api).publishBrandedVideo(anyString(), anyMap());
    }

    @Test
    void externalOfficialJoinDoesNotCoverDifferentCreatorOrInvite() throws Exception {
        officialJoined(1, 2, 3, "other-open", LINK);
        officialJoined(1, 2, 3, "open-id", LINK + "other/");
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(JSON.readTree(
                "{\"code\":1,\"message\":\"Reason: [HasOngoingCollabs].\"}"));

        assertEquals("JOIN_FAILED", submit(owner, "ext-mismatch-1", LINK).getJoinStatus());
        verify(api).joinCreatorCampaign(anyString(), anyMap());
        verify(api, never()).publishBrandedVideo(anyString(), anyMap());
    }

    @Test
    void externalAttachKeepsWhitelistSafeProviderDiagnostics() {
        officialJoined(1, 2, 3, "open-id", LINK);
        String requestId = "2026120721344089ABCDEF0123456789AB";
        when(api.publishBrandedVideo(anyString(), anyMap())).thenReturn(JSON.createObjectNode()
                .put("code", 40002).put("request_id", requestId)
                .put("message", "post_info.tto_invite_link: Invalid value " + LINK + " token=test-token\nsecond line"));

        Task task = submit(owner, "ext-safe-1", LINK);

        assertEquals("FAILED", task.getState());
        assertEquals("JOINED", task.getJoinStatus());
        assertEquals("TikTok rejected the request (40002): post_info.tto_invite_link: invalid value; request_id="
                + requestId, task.getError());
        assertFalse(task.getError().contains(LINK));
        assertFalse(task.getError().contains("test-token"));
        verify(api, never()).joinCreatorCampaign(anyString(), anyMap());
    }

    private Task submit(Owner target, String key, String invite) {
        return service.submit(target, key, TkBusinessSubmissionService.ATTACH, Collections.singletonList(invite),
                () -> VIDEO, invite, "text", null, "VIDEO");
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
