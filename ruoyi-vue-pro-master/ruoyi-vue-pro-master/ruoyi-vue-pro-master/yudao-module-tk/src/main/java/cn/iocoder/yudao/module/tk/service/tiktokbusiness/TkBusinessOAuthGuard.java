package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
@RequiredArgsConstructor
public class TkBusinessOAuthGuard {
    public static final String OPEN_REDIRECT = "OPEN_REDIRECT";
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
        if (OPEN_REDIRECT.equals(authType) && jdbc.queryForList("SELECT w.workspace_id FROM tk_business_open_workspace w"
                + " JOIN tk_business_open_auth_session s ON w.client_id=s.client_id AND w.workspace_id=s.workspace_id"
                + " AND w.tenant_id=s.tenant_id AND w.company_id=s.company_id"
                + " WHERE s.kind=? AND s.provider_state=? AND w.tenant_id=? AND w.company_id=? AND w.operator_id=?"
                + " AND w.enabled=1 FOR UPDATE", String.class, kind.name(), state, tenant, company, operator).isEmpty()) {
            throw new IllegalStateException("Workspace approval changed; restart authorization");
        }
        save.run();
    }

    public static void requireOwner(Long tenant, Long company, Long accountTenant, Long accountCompany) {
        if (!Objects.equals(tenant, accountTenant) || !Objects.equals(company, accountCompany)) {
            throw new IllegalStateException("TikTok account belongs to a different company");
        }
    }
}
