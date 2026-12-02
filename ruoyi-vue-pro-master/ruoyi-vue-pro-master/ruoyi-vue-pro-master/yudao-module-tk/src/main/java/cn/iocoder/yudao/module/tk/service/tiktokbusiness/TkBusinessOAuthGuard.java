package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiIds;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TkBusinessOAuthGuard {
    public static final String OPEN_REDIRECT = "OPEN_REDIRECT";
    public static final String RELAY_REDIRECT = "RELAY_REDIRECT";
    private final JdbcTemplate jdbc;

    public enum Kind {
        ORGANIC("tk_tiktok_business_auth_session"), BRAND_TCM("tk_tiktok_tto_tcm_auth_session");
        private final String table;
        Kind(String table) { this.table = table; }
    }

    public boolean claim(Kind kind, Long id, Long tenant, Long company) {
        return jdbc.update("UPDATE " + kind.table + " SET status='PROCESSING' WHERE id=? AND tenant_id=?"
                + " AND company_id=? AND deleted=0 AND status='WAITING' AND expire_time>CURRENT_TIMESTAMP", id, tenant, company) == 1;
    }

    @Transactional
    public void persist(Kind kind, String authType, String state, Long tenant, Long company, Long operator, Runnable save) {
        if (RELAY_REDIRECT.equals(authType)) relaySession(kind, state, tenant, company);
        if (OPEN_REDIRECT.equals(authType) && jdbc.queryForList("SELECT w.workspace_id FROM tk_business_open_workspace w"
                + " JOIN tk_business_open_auth_session s ON w.client_id=s.client_id AND w.workspace_id=s.workspace_id"
                + " AND w.tenant_id=s.tenant_id AND w.company_id=s.company_id"
                + " WHERE s.kind=? AND s.provider_state=? AND w.tenant_id=? AND w.company_id=? AND w.operator_id=?"
                + " AND w.enabled=1 FOR UPDATE", String.class, kind.name(), state, tenant, company, operator).isEmpty()) {
            throw new IllegalStateException("Workspace approval changed; restart authorization");
        }
        save.run();
    }

    private RelaySession relaySession(Kind kind, String state, Long tenant, Long company) {
        List<RelaySession> rows = jdbc.query("SELECT s.session_id,s.client_id FROM tk_business_open_auth_session s"
                        + " JOIN tk_open_api_client a ON a.client_id=s.client_id AND a.deleted=0 AND a.status=0"
                        + " AND s.tenant_id=-CAST(a.id AS SIGNED) AND s.company_id=s.tenant_id"
                        + " WHERE s.kind=? AND s.provider_state=? AND s.tenant_id=? AND s.company_id=? AND s.workspace_id=? FOR UPDATE",
                (rs, i) -> new RelaySession(rs.getString(1), rs.getString(2)), kind.name(), state, tenant, company,
                TkBusinessOpenService.RELAY);
        if (rows.size() != 1) throw new IllegalStateException("Business API authorization is no longer valid");
        return rows.get(0);
    }

    public void bindRelay(Kind kind, String authType, String state, Long tenant, Long company, Long account) {
        if (!RELAY_REDIRECT.equals(authType)) return;
        RelaySession session = relaySession(kind, state, tenant, company);
        String connection;
        if (kind == Kind.ORGANIC) {
            jdbc.update("INSERT INTO tk_business_open_connection (connection_id,client_id,workspace_id,tenant_id,company_id,account_id)"
                            + " VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE enabled=1", TkOpenApiIds.next("bizconn"),
                    session.client, TkBusinessOpenService.RELAY, tenant, company, account);
            connection = jdbc.queryForObject("SELECT connection_id FROM tk_business_open_connection"
                            + " WHERE client_id=? AND workspace_id=? AND tenant_id=? AND company_id=? AND account_id=?",
                    String.class, session.client, TkBusinessOpenService.RELAY, tenant, company, account);
        } else {
            jdbc.update("INSERT INTO tk_business_relay_brand (connection_id,client_id,partition_id,account_id)"
                            + " VALUES (?,?,?,?) ON DUPLICATE KEY UPDATE account_id=account_id", TkOpenApiIds.next("bizbrand"),
                    session.client, tenant, account);
            connection = jdbc.queryForObject("SELECT connection_id FROM tk_business_relay_brand"
                    + " WHERE client_id=? AND partition_id=? AND account_id=?", String.class, session.client, tenant, account);
        }
        jdbc.update("INSERT INTO tk_business_relay_auth_result (session_id,connection_id) VALUES (?,?)", session.id, connection);
    }

    @lombok.AllArgsConstructor
    private static class RelaySession { final String id, client; }

    public static void requireOwner(Long tenant, Long company, Long accountTenant, Long accountCompany) {
        if (!Objects.equals(tenant, accountTenant) || !Objects.equals(company, accountCompany)) {
            throw new IllegalStateException("TikTok account belongs to a different company");
        }
    }
}
