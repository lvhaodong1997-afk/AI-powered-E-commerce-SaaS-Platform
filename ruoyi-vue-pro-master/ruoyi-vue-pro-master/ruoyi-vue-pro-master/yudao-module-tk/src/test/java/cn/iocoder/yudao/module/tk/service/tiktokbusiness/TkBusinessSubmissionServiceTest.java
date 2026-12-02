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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TkBusinessSubmissionServiceTest {
    private static final String LINK = "https://www.tiktok.com/t/official/";
    private static final List<String> VIDEO = Collections.singletonList("https://tkpublish.example.com/video.mp4");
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

    private Task submit(String text) {
        return service.submit(owner, "key-1", TkBusinessSubmissionService.ATTACH, Collections.singletonList(text),
                () -> VIDEO, LINK, text, null, "VIDEO");
    }
}
