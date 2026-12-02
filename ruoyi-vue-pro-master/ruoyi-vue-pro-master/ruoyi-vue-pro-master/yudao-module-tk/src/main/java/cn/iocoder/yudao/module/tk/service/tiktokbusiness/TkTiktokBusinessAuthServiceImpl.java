package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAuthRedirectReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAuthRedirectRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessUrlPropertyRespVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAuthSessionDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAccountMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAuthSessionMapper;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import javax.annotation.Resource;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_USER_SCOPE_NOT_CONFIGURED;

@Service
@Validated
public class TkTiktokBusinessAuthServiceImpl implements TkTiktokBusinessAuthService {

    private static final int SESSION_MINUTES = 15;
    private static final Set<String> AUTHORIZE_HOSTS = new LinkedHashSet<>(Arrays.asList(
            "business-api.tiktok.com", "ads.tiktok.com", "www.tiktok.com", "tiktok.com"));

    @Resource
    private TkTiktokBusinessApiClient apiClient;
    @Resource
    private TkTiktokBusinessTokenCipher tokenCipher;
    @Resource
    private TkDataScopeService dataScopeService;
    @Resource
    private TkTiktokBusinessAuthSessionMapper authSessionMapper;
    @Resource
    private TkTiktokBusinessAccountMapper accountMapper;
    @Resource
    private TkBusinessOAuthGuard callbackGuard;

    @Override
    public TkTiktokBusinessAuthRedirectRespVO createRedirectUrl(TkTiktokBusinessAuthRedirectReqVO reqVO) {
        TkUserScope scope = dataScopeService.getCurrentScope();
        Long tenantId = resolveWritableTenantId(scope);
        Long companyId = resolveCompatibleCompanyId(reqVO.getCompanyId(), scope);
        return createRedirect(tenantId, companyId, scope.getUserId(), "REDIRECT");
    }

    public TkTiktokBusinessAuthRedirectRespVO createRedirectForApprovedWorkspace(Long tenantId, Long companyId, Long operatorId) {
        return createRedirect(tenantId, companyId, operatorId, TkBusinessOAuthGuard.OPEN_REDIRECT);
    }

    public TkTiktokBusinessAuthRedirectRespVO createRelayRedirect(long partition) {
        return createRedirect(partition, partition, null, TkBusinessOAuthGuard.RELAY_REDIRECT);
    }

    private TkTiktokBusinessAuthRedirectRespVO createRedirect(Long tenantId, Long companyId, Long operatorId, String authType) {
        String state = IdUtil.fastSimpleUUID();
        boolean configured = apiClient.isConfigured();
        String authorizeUrl = null;
        String failReason = null;
        if (configured) {
            try {
                authorizeUrl = appendState(apiClient.getAuthorizeUrl(), state);
            } catch (Exception ex) {
                configured = false;
                failReason = "TIKTOK_BUSINESS/authorize-url 无效：" + ex.getMessage();
            }
        } else {
            failReason = apiClient.missingConfigReason();
        }

        TkTiktokBusinessAuthSessionDO session = TkTiktokBusinessAuthSessionDO.builder()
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
        TenantUtils.execute(tenantId, () -> authSessionMapper.insert(session));

        TkTiktokBusinessAuthRedirectRespVO respVO = new TkTiktokBusinessAuthRedirectRespVO();
        respVO.setSessionId(session.getId());
        respVO.setState(state);
        respVO.setAuthorizeUrl(authorizeUrl);
        respVO.setStatus(session.getStatus());
        respVO.setFailReason(session.getFailReason());
        return respVO;
    }

    @Override
    public TkTiktokBusinessAuthCallbackResult handleCallback(String code, String authCode, String state,
                                                             String error, String errorDescription) {
        TkTiktokBusinessAuthSessionDO session = selectSessionByState(state);
        if (session == null || session.getExpireTime().isBefore(LocalDateTime.now())) {
            return TkTiktokBusinessAuthCallbackResult.of(false, "商务发布授权失败：授权会话不存在或已过期，请回到视频发布中心重新发起授权");
        }
        if (!callbackGuard.claim(TkBusinessOAuthGuard.Kind.ORGANIC, session.getId(), session.getTenantId(), session.getCompanyId())) {
            return TkTiktokBusinessAuthCallbackResult.of("SUCCESS".equals(session.getStatus()), "授权回调已处理或正在处理");
        }
        if (StrUtil.isNotBlank(error)) {
            session.setStatus("FAILED");
            session.setFailReason(StrUtil.blankToDefault(errorDescription, error));
            TenantUtils.execute(session.getTenantId(), () -> authSessionMapper.updateById(session));
            return TkTiktokBusinessAuthCallbackResult.of(false, "商务发布授权失败：" + session.getFailReason());
        }
        String resolvedCode = StrUtil.blankToDefault(authCode, code);
        if (StrUtil.isBlank(resolvedCode)) {
            session.setStatus("FAILED");
            session.setFailReason("TikTok 未返回授权 auth_code");
            TenantUtils.execute(session.getTenantId(), () -> authSessionMapper.updateById(session));
            return TkTiktokBusinessAuthCallbackResult.of(false, "商务发布授权失败：未返回授权 auth_code");
        }
        try {
            TenantUtils.execute(session.getTenantId(), () -> exchangeCodeAndSaveAccount(session, resolvedCode));
        } catch (Exception ex) {
            session.setStatus("FAILED");
            session.setFailReason("商务发布授权失败：" + ex.getMessage());
            TenantUtils.execute(session.getTenantId(), () -> authSessionMapper.updateById(session));
        }
        if ("SUCCESS".equals(session.getStatus())) {
            return TkTiktokBusinessAuthCallbackResult.of(true, "商务发布授权完成，商务账号列表已刷新");
        }
        return TkTiktokBusinessAuthCallbackResult.of(false, StrUtil.blankToDefault(session.getFailReason(), "商务发布授权失败"));
    }

    @Override
    public TkTiktokBusinessUrlPropertyRespVO getUrlPropertyGuide() {
        TkTiktokBusinessUrlPropertyRespVO respVO = new TkTiktokBusinessUrlPropertyRespVO();
        respVO.setProvider(TkTiktokBusinessApiClient.PROVIDER);
        respVO.setUrlPropertyDomain(apiClient.getUrlPropertyDomain());
        respVO.setOssOrigin(apiClient.getUrlPropertyOssOrigin());
        respVO.setContentPostingVerifiedPullDomainKey("TIKTOK/verified-pull-domain");
        respVO.setNote("请在 TikTok API for Business 应用中完成 URL property 验证，不要写入或覆盖 Content Posting 的 verified-pull-domain。");
        respVO.getChecklist().add("在商务开发者后台为发布域名 " + apiClient.getUrlPropertyDomain() + " 提交 URL property 验证（bucket tk-video-create）。");
        respVO.getChecklist().add("OSS 源站 " + apiClient.getUrlPropertyOssOrigin() + " 可作为识别来源说明，但不能替代商务 URL property，也不可写入 TIKTOK/verified-pull-domain。");
        respVO.getChecklist().add("后续 /business/video/publish/ 的 video_url 必须来自已验证域名 https://tkpublish.fnn.net.cn。工作台已提供「发布并挂载」；商务应用仍在审核中、凭证未填写时调用可能失败。成功标准是普通观众能点击 Watch Now。");
        return respVO;
    }

    static String appendState(String authorizeUrl, String state) {
        if (StrUtil.isBlank(authorizeUrl)) {
            throw new IllegalArgumentException("authorize-url 为空");
        }
        URI uri = URI.create(authorizeUrl.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getPort() != -1 || uri.getRawUserInfo() != null
                || !AUTHORIZE_HOSTS.contains(StrUtil.blankToDefault(uri.getHost(), "").toLowerCase())) {
            throw new IllegalArgumentException("authorize-url 必须是商务后台生成的 HTTPS 官方授权地址");
        }
        String encodedState = URLEncoder.encode(state, StandardCharsets.UTF_8);
        String query = uri.getRawQuery();
        if (StrUtil.isBlank(query)) {
            return stripFragment(uri) + "?state=" + encodedState;
        }
        String[] parts = query.split("&");
        StringBuilder rebuilt = new StringBuilder();
        boolean replaced = false;
        for (String part : parts) {
            if (StrUtil.isBlank(part)) {
                continue;
            }
            if (part.startsWith("state=")) {
                part = "state=" + encodedState;
                replaced = true;
            }
            if (rebuilt.length() > 0) {
                rebuilt.append('&');
            }
            rebuilt.append(part);
        }
        if (!replaced) {
            if (rebuilt.length() > 0) {
                rebuilt.append('&');
            }
            rebuilt.append("state=").append(encodedState);
        }
        return uri.getScheme() + "://" + uri.getHost() + StrUtil.blankToDefault(uri.getRawPath(), "/")
                + "?" + rebuilt;
    }

    private static String stripFragment(URI uri) {
        return uri.getScheme() + "://" + uri.getHost() + StrUtil.blankToDefault(uri.getRawPath(), "/");
    }

    private void exchangeCodeAndSaveAccount(TkTiktokBusinessAuthSessionDO session, String authCode) {
        JsonNode root = apiClient.exchangeAuthCode(authCode, apiClient.getRedirectUri());
        if (TkTiktokBusinessApiClient.isBusinessError(root)) {
            session.setStatus("FAILED");
            session.setFailReason("商务 Token 换取失败：" + summarize(root));
            authSessionMapper.updateById(session);
            return;
        }
        JsonNode data = root.path("data");
        if (data.isMissingNode() || data.isNull() || data.isEmpty()) {
            data = root;
        }
        String openId = TkTiktokBusinessApiClient.firstText(data, "open_id", "openId", "business_id", "creator_id");
        if (StrUtil.isBlank(openId)) {
            session.setStatus("FAILED");
            session.setFailReason("商务 Token 响应缺少 open_id：" + summarize(root));
            authSessionMapper.updateById(session);
            return;
        }
        String accessToken = TkTiktokBusinessApiClient.firstText(data, "access_token", "accessToken");
        String refreshToken = TkTiktokBusinessApiClient.firstText(data, "refresh_token", "refreshToken");
        if (StrUtil.isBlank(accessToken)) throw new IllegalStateException("TikTok returned no access token");
        TkTiktokBusinessApiClient.UserInfo userInfo = apiClient.queryUserInfo(accessToken, openId);
        JsonNode tokenData = data;
        callbackGuard.persist(TkBusinessOAuthGuard.Kind.ORGANIC, session.getAuthType(), session.getState(),
                session.getTenantId(), session.getCompanyId(), session.getUserId(),
                () -> saveAccount(session, openId, accessToken, refreshToken, tokenData, userInfo));
    }

    private void saveAccount(TkTiktokBusinessAuthSessionDO session, String openId, String accessToken,
                             String refreshToken, JsonNode data, TkTiktokBusinessApiClient.UserInfo userInfo) {
        TkTiktokBusinessAccountDO account = accountMapper.selectByTenantIdAndOpenId(session.getTenantId(), openId);
        if (account == null) {
            account = TkTiktokBusinessAccountDO.builder()
                    .companyId(session.getCompanyId())
                    .openId(openId)
                    .displayName("商务账号 " + StrUtil.subSuf(openId, Math.max(0, openId.length() - 6)))
                    .username(openId)
                    .status(0)
                    .build();
            account.setTenantId(session.getTenantId());
        } else {
            TkBusinessOAuthGuard.requireOwner(session.getTenantId(), session.getCompanyId(), account.getTenantId(), account.getCompanyId());
        }
        account.setScopes(StrUtil.blankToDefault(TkTiktokBusinessApiClient.firstText(data, "scope", "scopes"),
                apiClient.getDefaultScopes()));
        account.setAccessTokenCipher(tokenCipher.encrypt(accessToken));
        account.setRefreshTokenCipher(tokenCipher.encrypt(refreshToken));
        account.setAccessTokenExpireTime(LocalDateTime.now().plusSeconds(
                TkTiktokBusinessApiClient.firstLong(data, 86_400L, "expires_in", "expiresIn")));
        account.setRefreshTokenExpireTime(LocalDateTime.now().plusSeconds(
                TkTiktokBusinessApiClient.firstLong(data, 31_536_000L, "refresh_token_expires_in", "refresh_expires_in", "refreshExpiresIn")));
        account.setTokenStatus("VALID");
        account.setAuthStatus("AUTHORIZED");
        account.setStatus(0);
        account.setLastAuthTime(LocalDateTime.now());
        account.setFailReason(null);
        if (session.getUserId() != null) {
            account.setCreator(String.valueOf(session.getUserId()));
        }
        applyUserInfo(account, userInfo);
        if (account.getId() == null) {
            accountMapper.insert(account);
        } else {
            accountMapper.updateById(account);
        }
        callbackGuard.bindRelay(TkBusinessOAuthGuard.Kind.ORGANIC, session.getAuthType(), session.getState(),
                session.getTenantId(), session.getCompanyId(), account.getId());
        session.setStatus("SUCCESS");
        session.setFailReason(null);
        authSessionMapper.updateById(session);
    }

    static void applyUserInfo(TkTiktokBusinessAccountDO account, TkTiktokBusinessApiClient.UserInfo userInfo) {
        if (account == null || userInfo == null || !userInfo.isSuccess()) {
            return;
        }
        if (StrUtil.isNotBlank(userInfo.getDisplayName())) {
            account.setDisplayName(userInfo.getDisplayName().trim());
        }
        if (StrUtil.isNotBlank(userInfo.getUsername())) {
            account.setUsername(userInfo.getUsername().trim());
        }
        if (StrUtil.isNotBlank(userInfo.getAvatarUrl())) {
            account.setAvatarUrl(userInfo.getAvatarUrl().trim());
        }
    }

    private TkTiktokBusinessAuthSessionDO selectSessionByState(String state) {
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

    private String summarize(JsonNode root) {
        String body = root == null ? "" : root.toString();
        body = body.replaceAll("\"access_token\"\\s*:\\s*\"[^\"]*\"", "\"access_token\":\"***\"");
        body = body.replaceAll("\"refresh_token\"\\s*:\\s*\"[^\"]*\"", "\"refresh_token\":\"***\"");
        return body.length() > 240 ? body.substring(0, 240) : body;
    }
}
