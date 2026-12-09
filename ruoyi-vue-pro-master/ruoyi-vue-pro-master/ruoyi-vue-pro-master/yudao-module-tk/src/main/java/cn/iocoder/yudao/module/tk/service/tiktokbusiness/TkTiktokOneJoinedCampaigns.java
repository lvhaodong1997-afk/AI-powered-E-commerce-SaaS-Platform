package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokOneSavedInvites.JoinDetail;
import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokOneSavedInvites.JoinSource;
import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokOneSavedInvites.JoinState;

@Service
@RequiredArgsConstructor
@Slf4j
class TkTiktokOneJoinedCampaigns {
    private static final String MANUAL_SOURCE = "manual:user-reported-joined";
    private static final String OFFICIAL_SOURCE = "tto:official-join";
    private static final String JOIN_ROWS = " FROM tk_tiktok_one_campaign_join"
            + " WHERE tenant_id=? AND company_id=? AND business_account_id=? AND open_id=?"
            + " AND deleted=FALSE";
    private final JdbcTemplate jdbc;

    boolean contains(TkTiktokBusinessAccountDO account, String invite) {
        if (!canStore(account, invite)) return false;
        return Boolean.TRUE.equals(jdbc.query("SELECT open_id,official_invite_link" + JOIN_ROWS
                + " AND official_invite_link=? AND join_status='JOINED_CONFIRMED'", rs -> {
            while (rs.next()) {
                if (account.getOpenId().equals(rs.getString(1)) && invite.equals(rs.getString(2))) return true;
            }
            return false;
        }, account.getTenantId(), account.getCompanyId(), account.getId(), account.getOpenId(), invite));
    }

    JoinState status(TkTiktokBusinessAccountDO account, String invite) {
        return detail(account, invite).getState();
    }

    JoinDetail detail(TkTiktokBusinessAccountDO account, String invite) {
        JoinDetail empty = new JoinDetail(JoinState.NEEDS_JOIN, false, null, null, null, null, null);
        if (!canStore(account, invite)) return empty;
        int fragment = invite.indexOf('#');
        String base = fragment < 0 ? invite : invite.substring(0, fragment);
        String pattern = base.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "#%linkSource=%";
        // The production collation ignores case; creator IDs and invite tokens do not.
        return jdbc.query("SELECT open_id,official_invite_link,join_status,fail_reason,tiktok_request_id,create_time,creator,"
                + "COALESCE(joined_time,create_time) AS confirmed_at"
                + JOIN_ROWS + " AND (official_invite_link=? OR official_invite_link LIKE ? ESCAPE '!') ORDER BY id DESC", rs -> {
            JoinDetail latest = empty;
            JoinDetail recorded = null;
            while (rs.next()) {
                String stored = rs.getString(2);
                if (!account.getOpenId().equals(rs.getString(1))) continue;
                try {
                    if (!invite.equals(stored) && !invite.equals(TkTiktokOneSavedInvites.clean(stored))) continue;
                } catch (IllegalArgumentException ex) {
                    continue;
                }
                String state = rs.getString(3);
                if ("JOINED_CONFIRMED".equals(state)) {
                    String marker = rs.getString(7);
                    JoinSource source = MANUAL_SOURCE.equals(marker) ? JoinSource.MANUAL
                            : OFFICIAL_SOURCE.equals(marker) || safeRequestId(rs.getString(5)) != null
                            ? JoinSource.OFFICIAL : JoinSource.LEGACY;
                    JoinDetail detail = new JoinDetail(JoinState.JOINED_CONFIRMED, false, null, null, null,
                            source, rs.getObject("confirmed_at", LocalDateTime.class));
                    if (source == JoinSource.OFFICIAL) return detail;
                    if (recorded == null || (recorded.getSource() == JoinSource.LEGACY && source == JoinSource.MANUAL)) {
                        recorded = detail;
                    }
                    continue;
                }
                if (latest == empty && ("JOIN_FAILED".equals(state) || "UNKNOWN".equals(state) || "PENDING".equals(state))) {
                    JoinState outcome = "JOIN_FAILED".equals(state) ? JoinState.JOIN_FAILED : JoinState.UNKNOWN;
                    String reason = TkTiktokOneSavedInvites.safeDetail(rs.getString(4));
                    boolean ongoing = outcome == JoinState.UNKNOWN && TkTiktokOneSavedInvites.ONGOING_COLLABS.equals(reason);
                    latest = new JoinDetail(outcome, ongoing, reason, safeRequestId(rs.getString(5)),
                            rs.getObject(6, LocalDateTime.class), null, null);
                }
            }
            return recorded == null ? latest : recorded;
        }, account.getTenantId(), account.getCompanyId(), account.getId(), account.getOpenId(), invite, pattern);
    }

    void record(TkTiktokBusinessAccountDO account, String invite, JoinState state, JsonNode response) {
        String requestId = response == null ? null : TkTiktokBusinessApiClient.firstText(response, "request_id", "requestId");
        jdbc.update("INSERT INTO tk_tiktok_one_campaign_join (tenant_id,company_id,business_account_id,open_id,"
                        + "official_invite_link,join_status,tiktok_request_id,fail_reason,creator,joined_time) VALUES (?,?,?,?,?,?,?,?,?,"
                        + (state == JoinState.JOINED_CONFIRMED ? "CURRENT_TIMESTAMP" : "NULL") + ")",
                account.getTenantId(), account.getCompanyId(), account.getId(), account.getOpenId(), invite,
                state.name(), safeRequestId(requestId), TkTiktokOneSavedInvites.joinReason(state, response),
                state == JoinState.JOINED_CONFIRMED && confirmed(response) ? OFFICIAL_SOURCE : "");
    }

    void recordSuccess(TkTiktokBusinessAccountDO account, String invite, JsonNode response) {
        if (!canStore(account, invite) || !confirmed(response)) return;
        try {
            if (detail(account, invite).getSource() == JoinSource.OFFICIAL) return;
            record(account, invite, JoinState.JOINED_CONFIRMED, response);
        } catch (DataAccessException ex) {
            log.warn("[recordSuccess][could not persist TikTok One join for account({}), errorType({})]",
                    account.getId(), ex.getClass().getSimpleName());
        }
    }

    void recordRelayOutcome(TkTiktokBusinessAccountDO account, String invite, JsonNode response) {
        if (!canStore(account, invite)) return;
        JoinState outcome = TkTiktokOneSavedInvites.classify(response);
        if (outcome == JoinState.JOINED_CONFIRMED) {
            recordSuccess(account, invite, response);
            return;
        }
        try {
            record(account, invite, outcome, response);
        } catch (DataAccessException ex) {
            log.warn("[recordRelayOutcome][could not persist TikTok One join for account({}), errorType({})]",
                    account.getId(), ex.getClass().getSimpleName());
        }
    }

    static boolean confirmed(JsonNode response) {
        return response != null && "0".equals(response.path("code").asText())
                && !TkTiktokOneSavedInvites.hasOngoingCollabs(response)
                && !TkTiktokBusinessApiClient.isBusinessError(response);
    }

    private static String safeRequestId(String requestId) {
        return requestId != null && requestId.matches("[A-Za-z0-9_-]{1,128}") ? requestId : null;
    }

    private static boolean canStore(TkTiktokBusinessAccountDO account, String invite) {
        return account.getTenantId() != null && account.getCompanyId() != null && account.getId() != null
                && account.getOpenId() != null && !account.getOpenId().isEmpty()
                && invite != null && !invite.isEmpty() && invite.length() <= 1024;
    }
}
