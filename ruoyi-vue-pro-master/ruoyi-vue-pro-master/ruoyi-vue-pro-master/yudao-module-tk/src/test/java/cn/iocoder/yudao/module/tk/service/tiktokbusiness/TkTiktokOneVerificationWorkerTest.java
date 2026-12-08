package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAccountMapper;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmTokenCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TkTiktokOneVerificationWorkerTest {
    @Test
    void verifiesOnlyEligibleScopedJobsAndKeepsMissingAnchorUnknown() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE tk_business_submission (id VARCHAR(48) PRIMARY KEY, owner_key VARCHAR(190),"
                + " tenant_id BIGINT, company_id BIGINT, post_ids VARCHAR(2000), kind VARCHAR(24), state VARCHAR(24),"
                + " tto_invite_hash CHAR(64), tto_campaign_id VARCHAR(32), tto_association_status VARCHAR(24),"
                + " tto_anchor_status VARCHAR(24), tto_verified_at TIMESTAMP, tto_verify_due TIMESTAMP,"
                + " tto_verify_attempts INT DEFAULT 0, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        String invite = "https://www.tiktok.com/t/official/";
        String post = "7716743616554716430";
        String campaign = "7716467419099824142";
        String insert = "INSERT INTO tk_business_submission (id,owner_key,tenant_id,company_id,post_ids,kind,state,tto_invite_hash,tto_campaign_id) VALUES (?,?,?,?,?,'PUBLISH_AND_ATTACH','PUBLISH_COMPLETE',?,?)";
        jdbc.update(insert, "old", "admin:1:2", 1L, 2L, post, null, campaign);
        jdbc.update(insert, "new", "admin:1:2", 1L, 2L, post, DigestUtil.sha256Hex(invite), null);
        jdbc.update(insert, "external", "open:client:workspace", 1L, 2L, post, null, campaign);
        jdbc.update(insert, "orphan", "admin:1:2", 1L, 2L, post, null, null);
        TkTiktokTtoTcmAccountMapper accounts = mock(TkTiktokTtoTcmAccountMapper.class);
        TkTiktokTtoTcmTokenCipher cipher = mock(TkTiktokTtoTcmTokenCipher.class);
        TkTiktokBusinessApiClient api = mock(TkTiktokBusinessApiClient.class);
        TkTiktokTtoTcmAccountDO brand = TkTiktokTtoTcmAccountDO.builder().id(5L).companyId(2L)
                .ttoTcmAccountId("brand").accessTokenCipher("encrypted").status(0).build();
        brand.setTenantId(1L);
        when(accounts.selectFirstAuthorized(2L)).thenReturn(brand);
        when(cipher.decryptForVerification("encrypted")).thenReturn("token");
        when(api.listTcmCampaigns(eq("token"), eq("brand"), nullable(java.util.Collection.class), isNull(), eq(1), eq(5)))
                .thenReturn(new ObjectMapper().readTree("{\"code\":0,\"data\":{\"page_info\":{\"total_page\":1},\"campaigns\":[{"
                        + "\"campaign_id\":\"" + campaign + "\",\"invite_link\":\"" + invite + "\",\"video_ids\":[\"" + post + "\"]}]}}"));

        TkTiktokOneVerificationWorker worker = new TkTiktokOneVerificationWorker(jdbc, accounts, cipher, api);
        worker.verifyDue();
        worker.verifyDue();

        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM tk_business_submission WHERE tto_association_status='ASSOCIATED' AND tto_anchor_status='UNKNOWN'", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT SUM(tto_verify_attempts) FROM tk_business_submission WHERE id IN ('external','orphan')", Integer.class));
        verify(api).listTcmCampaigns("token", "brand", Collections.singletonList(campaign), null, 1, 5);
        verify(api).listTcmCampaigns("token", "brand", null, null, 1, 5);
        verifyNoMoreInteractions(api);
    }
}
