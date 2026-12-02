package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAuthRedirectRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAuthRedirectRespVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAuthSessionDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAuthSessionDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAuthSessionMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAuthSessionMapper;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiIds;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmAuthServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.*;

@Service
@RequiredArgsConstructor
public class TkBusinessOpenAuthorization {
    private final JdbcTemplate jdbc;
    private final TkTiktokBusinessAuthServiceImpl organic;
    private final TkTiktokTtoTcmAuthServiceImpl brand;
    private final TkTiktokBusinessAuthSessionMapper organicSessions;
    private final TkTiktokTtoTcmAuthSessionMapper brandSessions;

    @Transactional
    public SessionView start(String query, String kind) {
        boolean tcm = "BRAND_TCM".equals(kind);
        if (!tcm && !"ORGANIC".equals(kind)) throw invalid("Use ORGANIC or BRAND_TCM");
        TkBusinessOpenService.Scope scope = TkBusinessOpenService.scope(query, "manage");
        List<long[]> workspace = jdbc.query("SELECT tenant_id,company_id,operator_id FROM tk_business_open_workspace"
                        + " WHERE client_id=? AND workspace_id=? AND enabled=1 AND operator_id>0",
                (row, i) -> new long[]{row.getLong(1), row.getLong(2), row.getLong(3)}, scope.client, scope.workspace);
        if (workspace.size() != 1) throw missing();
        long[] owner = workspace.get(0);
        String url, state;
        if (tcm) {
            TkTiktokTtoTcmAuthRedirectRespVO session = TenantUtils.execute(owner[0],
                    () -> brand.createRedirectForApprovedWorkspace(owner[0], owner[1], owner[2]));
            url = session.getAuthorizeUrl();
            state = session.getState();
        } else {
            TkTiktokBusinessAuthRedirectRespVO session = TenantUtils.execute(owner[0],
                    () -> organic.createRedirectForApprovedWorkspace(owner[0], owner[1], owner[2]));
            url = session.getAuthorizeUrl();
            state = session.getState();
        }
        if (url == null || state == null) {
            throw TkOpenApiException.unavailable("BUSINESS_OAUTH_NOT_CONFIGURED", "TikTok authorization is not configured");
        }
        String id = TkOpenApiIds.next("bizauth");
        jdbc.update("INSERT INTO tk_business_open_auth_session (session_id,client_id,workspace_id,tenant_id,company_id,kind,provider_state)"
                        + " VALUES (?,?,?,?,?,?,?)", id, scope.client, scope.workspace, owner[0], owner[1], kind, state);
        return new SessionView(id, kind, "WAITING", url);
    }

    public SessionView status(String query, String id) {
        TkBusinessOpenService.Scope scope = TkBusinessOpenService.scope(query, "manage");
        List<SessionRef> matches = jdbc.query("SELECT s.tenant_id,s.company_id,s.kind,s.provider_state FROM tk_business_open_auth_session s"
                        + " JOIN tk_business_open_workspace w ON w.client_id=s.client_id AND w.workspace_id=s.workspace_id"
                        + " AND w.tenant_id=s.tenant_id AND w.company_id=s.company_id AND w.enabled=1"
                        + " WHERE s.session_id=? AND s.client_id=? AND s.workspace_id=?",
                (row, i) -> new SessionRef(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4)),
                id, scope.client, scope.workspace);
        if (matches.size() != 1) throw missing();
        SessionRef ref = matches.get(0);
        if ("BRAND_TCM".equals(ref.kind)) {
            TkTiktokTtoTcmAuthSessionDO session = TenantUtils.execute(ref.tenant, () -> brandSessions.selectByState(ref.state));
            if (session == null || !Long.valueOf(ref.company).equals(session.getCompanyId())) throw missing();
            return new SessionView(id, ref.kind, visible(session.getStatus(), session.getExpireTime()), null);
        }
        TkTiktokBusinessAuthSessionDO session = TenantUtils.execute(ref.tenant, () -> organicSessions.selectByState(ref.state));
        if (session == null || !Long.valueOf(ref.company).equals(session.getCompanyId())) throw missing();
        return new SessionView(id, ref.kind, visible(session.getStatus(), session.getExpireTime()), null);
    }

    private static String visible(String status, LocalDateTime expires) {
        return ("WAITING".equals(status) || "PROCESSING".equals(status)) && expires.isBefore(LocalDateTime.now())
                ? "EXPIRED" : status;
    }

    @Value
    private static class SessionRef { long tenant, company; String kind, state; }

    @Value
    public static class SessionView { String sessionId, kind, state, authorizeUrl; }
}
