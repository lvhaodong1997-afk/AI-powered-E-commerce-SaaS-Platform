package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
class TkTiktokOneJoinedCampaigns {
    private static final String SELECT = "SELECT open_id,official_invite_link FROM tk_tiktok_one_campaign_join"
            + " WHERE tenant_id=? AND company_id=? AND business_account_id=? AND open_id=?"
            + " AND official_invite_link=? AND join_status='JOINED_CONFIRMED' AND deleted=FALSE";
    private final JdbcTemplate jdbc;

    boolean contains(TkTiktokBusinessAccountDO account, String invite) {
        if (!canStore(account, invite)) return false;
        // The production collation ignores case; creator IDs and invite tokens do not.
        return Boolean.TRUE.equals(jdbc.query(SELECT, rs -> {
            while (rs.next()) {
                if (account.getOpenId().equals(rs.getString(1)) && invite.equals(rs.getString(2))) return true;
            }
            return false;
        }, account.getTenantId(), account.getCompanyId(), account.getId(), account.getOpenId(), invite));
    }

    void recordSuccess(TkTiktokBusinessAccountDO account, String invite, JsonNode response) {
        if (!canStore(account, invite) || !confirmed(response)) return;
        try {
            if (contains(account, invite)) return;
            String requestId = TkTiktokBusinessApiClient.firstText(response, "request_id", "requestId");
            jdbc.update("INSERT INTO tk_tiktok_one_campaign_join (tenant_id,company_id,business_account_id,open_id,"
                            + "official_invite_link,join_status,tiktok_request_id,joined_time) VALUES (?,?,?,?,?,'JOINED_CONFIRMED',?,CURRENT_TIMESTAMP)",
                    account.getTenantId(), account.getCompanyId(), account.getId(), account.getOpenId(), invite,
                    requestId != null && requestId.length() <= 128 ? requestId : null);
        } catch (DataAccessException ex) {
            log.warn("[recordSuccess][could not persist TikTok One join for account({}), errorType({})]",
                    account.getId(), ex.getClass().getSimpleName());
        }
    }

    static boolean confirmed(JsonNode response) {
        return response != null && "0".equals(response.path("code").asText())
                && !TkTiktokBusinessApiClient.isBusinessError(response);
    }

    private static boolean canStore(TkTiktokBusinessAccountDO account, String invite) {
        return account.getTenantId() != null && account.getCompanyId() != null && account.getId() != null
                && account.getOpenId() != null && !account.getOpenId().isEmpty()
                && invite != null && !invite.isEmpty() && invite.length() <= 1024;
    }
}
