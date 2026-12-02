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
import java.time.ZoneId;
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
        List<long[]> workspace = scope.relay() ? jdbc.query("SELECT id FROM tk_open_api_client"
                        + " WHERE BINARY client_id=? AND deleted=0 AND status=0 AND id>0",
                (row, i) -> new long[]{-row.getLong(1), -row.getLong(1), 0L}, scope.client)
                : jdbc.query("SELECT tenant_id,company_id,operator_id FROM tk_business_open_workspace"
                        + " WHERE client_id=? AND workspace_id=? AND enabled=1 AND operator_id>0",
                (row, i) -> new long[]{row.getLong(1), row.getLong(2), row.getLong(3)}, scope.client, scope.workspace);
        if (workspace.size() != 1) throw missing();
        long[] owner = workspace.get(0);
        String url, state;
        LocalDateTime expires;
        if (tcm) {
            TkTiktokTtoTcmAuthRedirectRespVO session = TenantUtils.execute(owner[0],
                    () -> scope.relay() ? brand.createRelayRedirect(owner[0])
                            : brand.createRedirectForApprovedWorkspace(owner[0], owner[1], owner[2]));
            url = session.getAuthorizeUrl();
            state = session.getState();
            expires = scope.relay() ? TenantUtils.execute(owner[0], () -> brandSessions.selectByState(state)).getExpireTime() : null;
        } else {
            TkTiktokBusinessAuthRedirectRespVO session = TenantUtils.execute(owner[0],
                    () -> scope.relay() ? organic.createRelayRedirect(owner[0])
                            : organic.createRedirectForApprovedWorkspace(owner[0], owner[1], owner[2]));
            url = session.getAuthorizeUrl();
            state = session.getState();
            expires = scope.relay() ? TenantUtils.execute(owner[0], () -> organicSessions.selectByState(state)).getExpireTime() : null;
        }
        if (url == null || state == null) {
            throw TkOpenApiException.unavailable("BUSINESS_OAUTH_NOT_CONFIGURED", "TikTok authorization is not configured");
        }
        String id = TkOpenApiIds.next("bizauth");
        jdbc.update("INSERT INTO tk_business_open_auth_session (session_id,client_id,workspace_id,tenant_id,company_id,kind,provider_state)"
                        + " VALUES (?,?,?,?,?,?,?)", id, scope.client, scope.workspace, owner[0], owner[1], kind, state);
        return new SessionView(id, kind, "WAITING", url, timestamp(expires), null, null);
    }

    public SessionView status(String query, String id) {
        TkBusinessOpenService.Scope scope = TkBusinessOpenService.scope(query, "manage");
        String owner = scope.relay() ? " JOIN tk_open_api_client a ON a.client_id=s.client_id AND a.deleted=0 AND a.status=0"
                        + " AND s.tenant_id=-CAST(a.id AS SIGNED) AND s.company_id=s.tenant_id"
                : " JOIN tk_business_open_workspace w ON w.client_id=s.client_id AND w.workspace_id=s.workspace_id"
                        + " AND w.tenant_id=s.tenant_id AND w.company_id=s.company_id AND w.enabled=1";
        List<SessionRef> matches = jdbc.query("SELECT s.tenant_id,s.company_id,s.kind,s.provider_state FROM tk_business_open_auth_session s"
                        + owner
                        + " WHERE s.session_id=? AND s.client_id=? AND s.workspace_id=?",
                (row, i) -> new SessionRef(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4)),
                id, scope.client, scope.workspace);
        if (matches.size() != 1) throw missing();
        SessionRef ref = matches.get(0);
        if ("BRAND_TCM".equals(ref.kind)) {
            TkTiktokTtoTcmAuthSessionDO session = TenantUtils.execute(ref.tenant, () -> brandSessions.selectByState(ref.state));
            if (session == null || !Long.valueOf(ref.company).equals(session.getCompanyId())) throw missing();
            return view(scope, id, ref, session.getStatus(), session.getExpireTime());
        }
        TkTiktokBusinessAuthSessionDO session = TenantUtils.execute(ref.tenant, () -> organicSessions.selectByState(ref.state));
        if (session == null || !Long.valueOf(ref.company).equals(session.getCompanyId())) throw missing();
        return view(scope, id, ref, session.getStatus(), session.getExpireTime());
    }

    private SessionView view(TkBusinessOpenService.Scope scope, String id, SessionRef ref, String state, LocalDateTime expiry) {
        String connectionId = null, brandConnectionId = null;
        if (scope.relay() && "SUCCESS".equals(state)) {
            List<String> ids = jdbc.queryForList("SELECT connection_id FROM tk_business_relay_auth_result WHERE session_id=?",
                    String.class, id);
            if (ids.size() != 1) state = "FAILED";
            else if ("ORGANIC".equals(ref.kind)) connectionId = ids.get(0);
            else brandConnectionId = ids.get(0);
        }
        return new SessionView(id, ref.kind, visible(state, expiry), null, scope.relay() ? timestamp(expiry) : null,
                connectionId, brandConnectionId);
    }

    private static String timestamp(LocalDateTime value) {
        return value == null ? null : value.atZone(ZoneId.systemDefault()).toInstant().toString();
    }

    private static String visible(String status, LocalDateTime expires) {
        return ("WAITING".equals(status) || "PROCESSING".equals(status)) && expires.isBefore(LocalDateTime.now())
                ? "EXPIRED" : status;
    }

    @Value
    private static class SessionRef { long tenant, company; String kind, state; }

    @Value
    public static class SessionView {
        String sessionId, kind, state, authorizeUrl;
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String expiresAt;
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String connectionId, brandConnectionId;
    }
}
