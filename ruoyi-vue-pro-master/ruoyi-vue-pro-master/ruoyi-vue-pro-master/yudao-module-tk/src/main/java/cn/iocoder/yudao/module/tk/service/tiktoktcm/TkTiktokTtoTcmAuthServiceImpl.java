package cn.iocoder.yudao.module.tk.service.tiktoktcm;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAuthRedirectReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAuthRedirectRespVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAuthSessionDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAccountMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAuthSessionMapper;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessApiClient;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOAuthGuard;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import javax.annotation.Resource;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_USER_SCOPE_NOT_CONFIGURED;

@Service
@Validated
public class TkTiktokTtoTcmAuthServiceImpl implements TkTiktokTtoTcmAuthService {

    private static final int SESSION_MINUTES = 60;
    private static final Set<String> AUTHORIZE_HOSTS = new LinkedHashSet<>(Arrays.asList(
            "business-api.tiktok.com", "ads.tiktok.com", "www.tiktok.com", "tiktok.com"));

    @Resource
    private TkTiktokBusinessApiClient apiClient;
    @Resource
    private TkTiktokTtoTcmTokenCipher tokenCipher;
    @Resource
    private TkDataScopeService dataScopeService;
    @Resource
    private TkTiktokTtoTcmAuthSessionMapper authSessionMapper;
    @Resource
    private TkTiktokTtoTcmAccountMapper accountMapper;
    @Resource
    private TkBusinessOAuthGuard callbackGuard;

    @Override
    public TkTiktokTtoTcmAuthRedirectRespVO createRedirectUrl(TkTiktokTtoTcmAuthRedirectReqVO reqVO) {
        TkUserScope scope = dataScopeService.getCurrentScope();
        Long tenantId = resolveWritableTenantId(scope);
        Long companyId = resolveCompatibleCompanyId(reqVO == null ? null : reqVO.getCompanyId(), scope);
        return createRedirect(tenantId, companyId, scope.getUserId(), "REDIRECT");
    }

    public TkTiktokTtoTcmAuthRedirectRespVO createRedirectForApprovedWorkspace(Long tenantId, Long companyId, Long operatorId) {
        return createRedirect(tenantId, companyId, operatorId, TkBusinessOAuthGuard.OPEN_REDIRECT);
    }

    public TkTiktokTtoTcmAuthRedirectRespVO createRelayRedirect(long partition) {
        return createRedirect(partition, partition, null, TkBusinessOAuthGuard.RELAY_REDIRECT);
    }

    private TkTiktokTtoTcmAuthRedirectRespVO createRedirect(Long tenantId, Long companyId, Long operatorId, String authType) {
        String state = IdUtil.fastSimpleUUID();
        boolean configured = apiClient.isTcmAuthConfigured();
        String authorizeUrl = null;
        String failReason = null;
        if (configured) {
            try {
                authorizeUrl = appendState(apiClient.getTcmAuthorizeUrl(), state);
            } catch (Exception ex) {
                configured = false;
                failReason = "TIKTOK_TTO_TCM/authorize-url 无效：" + ex.getMessage();
            }
        } else {
            failReason = apiClient.missingTcmConfigReason();
        }

        TkTiktokTtoTcmAuthSessionDO session = TkTiktokTtoTcmAuthSessionDO.builder()
                .companyId(companyId)
                .userId(operatorId)
                .authType(authType)
                .state(state)
                .authorizeUrl(authorizeUrl)
                .status(configured ? "WAITING" : "CONFIG_REQUIRED")
                .failReason(failReason)
                .expireTime(LocalDateTime.now().plusMinutes(SESSION_MINUTES))
                .build();
        session.setTenantId(tenantId);
        if (operatorId != null) {
            session.setCreator(String.valueOf(operatorId));
        }
        TenantUtils.execute(tenantId, () -> authSessionMapper.insert(session));

        TkTiktokTtoTcmAuthRedirectRespVO respVO = new TkTiktokTtoTcmAuthRedirectRespVO();
        respVO.setAuthorizeUrl(authorizeUrl);
        respVO.setState(state);
        respVO.setConfigured(configured);
        respVO.setFailReason(failReason);
        respVO.setRegisteredRedirectUri(TkTiktokOneAttachRules.REGISTERED_TCM_CALLBACK);
        return respVO;
    }

    @Override
    public TkTiktokTtoTcmAuthCallbackResult handleCallback(String code, String authCode, String state,
                                                           String error, String errorDescription) {
        TkTiktokTtoTcmAuthSessionDO session = selectSessionByState(state);
        if (session == null || session.getExpireTime().isBefore(LocalDateTime.now())) {
            return TkTiktokTtoTcmAuthCallbackResult.of(false, "品牌 TCM 授权失败：授权会话不存在或已过期，请回到视频发布中心重新发起授权");
        }
        if (!callbackGuard.claim(TkBusinessOAuthGuard.Kind.BRAND_TCM, session.getId(), session.getTenantId(), session.getCompanyId())) {
            return TkTiktokTtoTcmAuthCallbackResult.of("SUCCESS".equals(session.getStatus()), "授权回调已处理或正在处理");
        }
        if (StrUtil.isNotBlank(error)) {
            session.setStatus("FAILED");
            session.setFailReason(StrUtil.blankToDefault(errorDescription, error));
            TenantUtils.execute(session.getTenantId(), () -> authSessionMapper.updateById(session));
            return TkTiktokTtoTcmAuthCallbackResult.of(false, "品牌 TCM 授权失败：" + session.getFailReason());
        }
        String resolvedCode = StrUtil.blankToDefault(authCode, code);
        if (StrUtil.isBlank(resolvedCode)) {
            session.setStatus("FAILED");
            session.setFailReason("TikTok 未返回授权 auth_code");
            TenantUtils.execute(session.getTenantId(), () -> authSessionMapper.updateById(session));
            return TkTiktokTtoTcmAuthCallbackResult.of(false, "品牌 TCM 授权失败：未返回授权 auth_code");
        }
        try {
            TenantUtils.execute(session.getTenantId(), () -> exchangeCodeAndSaveAccount(session, resolvedCode));
        } catch (Exception ex) {
            session.setStatus("FAILED");
            session.setFailReason("品牌 TCM 授权失败：" + ex.getMessage());
            TenantUtils.execute(session.getTenantId(), () -> authSessionMapper.updateById(session));
        }
        if ("SUCCESS".equals(session.getStatus())) {
            return TkTiktokTtoTcmAuthCallbackResult.of(true, "品牌 TCM 授权完成，可用 /tto/tcm/campaign/ 拉取官方邀请链接");
        }
        return TkTiktokTtoTcmAuthCallbackResult.of(false, StrUtil.blankToDefault(session.getFailReason(), "品牌 TCM 授权失败"));
    }

    private void exchangeCodeAndSaveAccount(TkTiktokTtoTcmAuthSessionDO session, String authCode) {
        JsonNode root = apiClient.exchangeTcmAuthCode(authCode);
        if (TkTiktokBusinessApiClient.isBusinessError(root)) {
            session.setStatus("FAILED");
            session.setFailReason("TCM Token 换取失败（/oauth2/access_token/ v1.3）：" + summarize(root));
            authSessionMapper.updateById(session);
            return;
        }
        JsonNode data = dataNode(root);
        String accessToken = TkTiktokBusinessApiClient.firstText(data, "access_token", "accessToken");
        if (StrUtil.isBlank(accessToken)) {
            session.setStatus("FAILED");
            session.setFailReason("TCM Token 响应缺少 access_token：" + summarize(root));
            authSessionMapper.updateById(session);
            return;
        }
        JsonNode tcmRoot = apiClient.listAuthorizedTcmAccounts(accessToken);
        if (TkTiktokBusinessApiClient.isBusinessError(tcmRoot)) {
            session.setStatus("FAILED");
            session.setFailReason("调用 /tto/oauth2/tcm/ 失败：" + summarize(tcmRoot));
            authSessionMapper.updateById(session);
            return;
        }
        List<String> accountIds = textArray(dataNode(tcmRoot), "tto_tcm_account_ids", "ttoTcmAccountIds");
        if (accountIds.isEmpty()) {
            session.setStatus("FAILED");
            session.setFailReason(" /tto/oauth2/tcm/ 未返回 tto_tcm_account_ids，请确认授权的是 TikTok One Creator Marketplace 账户");
            authSessionMapper.updateById(session);
            return;
        }
        callbackGuard.persist(TkBusinessOAuthGuard.Kind.BRAND_TCM, session.getAuthType(), session.getState(),
                session.getTenantId(), session.getCompanyId(), session.getUserId(),
                () -> saveAccount(session, data, accessToken, accountIds));
    }

    private void saveAccount(TkTiktokTtoTcmAuthSessionDO session, JsonNode data, String accessToken, List<String> accountIds) {
        String primaryId = accountIds.get(0);
        TkTiktokTtoTcmAccountDO account = accountMapper.selectByTcmAccountId(primaryId);
        if (account == null) {
            account = TkTiktokTtoTcmAccountDO.builder()
                    .companyId(session.getCompanyId())
                    .ttoTcmAccountId(primaryId)
                    .displayName("TCM " + StrUtil.subSuf(primaryId, Math.max(0, primaryId.length() - 6)))
                    .status(0)
                    .build();
            account.setTenantId(session.getTenantId());
        } else {
            TkBusinessOAuthGuard.requireOwner(session.getTenantId(), session.getCompanyId(), account.getTenantId(), account.getCompanyId());
        }
        account.setTtoTcmAccountIds(String.join(",", accountIds));
        account.setAdvertiserIds(String.join(",", textArray(data, "advertiser_ids", "advertiserIds")));
        account.setScopes(stringify(data.get("scope") == null || data.get("scope").isMissingNode()
                ? data.get("scopes") : data.get("scope")));
        account.setAccessTokenCipher(tokenCipher.encrypt(accessToken));
        account.setTokenStatus("VALID");
        account.setAuthStatus("AUTHORIZED");
        account.setStatus(0);
        account.setLastAuthTime(LocalDateTime.now());
        account.setFailReason(null);
        if (session.getUserId() != null) {
            account.setCreator(String.valueOf(session.getUserId()));
        }
        if (account.getId() == null) {
            accountMapper.insert(account);
        } else {
            accountMapper.updateById(account);
        }
        callbackGuard.bindRelay(TkBusinessOAuthGuard.Kind.BRAND_TCM, session.getAuthType(), session.getState(),
                session.getTenantId(), session.getCompanyId(), account.getId());
        session.setStatus("SUCCESS");
        session.setFailReason(null);
        authSessionMapper.updateById(session);
    }

    private TkTiktokTtoTcmAuthSessionDO selectSessionByState(String state) {
        if (StrUtil.isBlank(state)) {
            return null;
        }
        if (TenantContextHolder.getTenantId() == null) {
            return TenantUtils.executeIgnore(() -> authSessionMapper.selectByState(state));
        }
        return authSessionMapper.selectByState(state);
    }

    private Long resolveWritableTenantId(TkUserScope scope) {
        if (scope.getTenantId() == null || scope.getTenantId() <= 0) {
            throw exception(TK_USER_SCOPE_NOT_CONFIGURED);
        }
        return scope.getTenantId();
    }

    private Long resolveCompatibleCompanyId(Long requestedCompanyId, TkUserScope scope) {
        Long companyId = dataScopeService.getWritableCompanyId(requestedCompanyId);
        return companyId == null ? scope.getTenantId() : companyId;
    }

    static String appendState(String authorizeUrl, String state) {
        if (StrUtil.isBlank(authorizeUrl)) {
            throw new IllegalArgumentException("authorize-url 为空");
        }
        URI uri = URI.create(authorizeUrl.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getPort() != -1 || uri.getRawUserInfo() != null
                || !AUTHORIZE_HOSTS.contains(StrUtil.blankToDefault(uri.getHost(), "").toLowerCase())) {
            throw new IllegalArgumentException("authorize-url 必须是商务后台生成的 Advertiser authorization URL");
        }
        String encodedState = URLEncoder.encode(state, StandardCharsets.UTF_8);
        String base = stripQueryAndFragment(uri);
        String query = uri.getRawQuery();
        if (StrUtil.isBlank(query)) {
            return base + "?state=" + encodedState;
        }
        StringBuilder rebuilt = new StringBuilder();
        boolean replaced = false;
        for (String part : query.split("&")) {
            if (StrUtil.startWithIgnoreCase(part, "state=")) {
                if (!replaced) {
                    appendQuery(rebuilt, "state=" + encodedState);
                    replaced = true;
                }
                continue;
            }
            if (StrUtil.isNotBlank(part)) {
                appendQuery(rebuilt, part);
            }
        }
        if (!replaced) {
            appendQuery(rebuilt, "state=" + encodedState);
        }
        return base + "?" + rebuilt;
    }

    private static void appendQuery(StringBuilder rebuilt, String part) {
        if (rebuilt.length() > 0) {
            rebuilt.append('&');
        }
        rebuilt.append(part);
    }

    private static String stripQueryAndFragment(URI uri) {
        String value = uri.toString();
        int hash = value.indexOf('#');
        if (hash >= 0) {
            value = value.substring(0, hash);
        }
        int q = value.indexOf('?');
        return q >= 0 ? value.substring(0, q) : value;
    }

    private static JsonNode dataNode(JsonNode root) {
        JsonNode data = root.path("data");
        return data.isMissingNode() || data.isNull() || data.isEmpty() ? root : data;
    }

    private static List<String> textArray(JsonNode data, String... fieldNames) {
        List<String> values = new ArrayList<>();
        for (String fieldName : fieldNames) {
            JsonNode node = data.path(fieldName);
            if (node.isArray()) {
                for (JsonNode item : node) {
                    if (StrUtil.isNotBlank(item.asText(null))) {
                        values.add(item.asText());
                    }
                }
            } else if (StrUtil.isNotBlank(node.asText(null))) {
                values.add(node.asText());
            }
            if (!values.isEmpty()) {
                return values;
            }
        }
        return values;
    }

    private static String stringify(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isArray() || node.isObject()) {
            return node.toString();
        }
        return node.asText(null);
    }

    private String summarize(JsonNode root) {
        String body = root == null ? "" : root.toString();
        body = body.replaceAll("\"access_token\"\\s*:\\s*\"[^\"]*\"", "\"access_token\":\"***\"");
        body = body.replaceAll("\"secret\"\\s*:\\s*\"[^\"]*\"", "\"secret\":\"***\"");
        return body.length() > 240 ? body.substring(0, 240) : body;
    }
}
