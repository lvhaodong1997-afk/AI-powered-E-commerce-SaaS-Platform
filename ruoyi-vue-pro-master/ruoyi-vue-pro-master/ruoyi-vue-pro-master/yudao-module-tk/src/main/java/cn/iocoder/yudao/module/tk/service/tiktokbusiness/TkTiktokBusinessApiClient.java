package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.service.config.TkApiKeyConfigService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * TikTok API for Business (Organic) client. Host business-api.tiktok.com.
 * Do not reuse {@code TkTiktokApiClient.TOKEN_URL} or Content Posting form-urlencoded OAuth.
 *
 * Step 3+ (not implemented here): POST /open_api/v1.3/business/video/publish/
 * with Access-Token, business_id=open_id, verified video_url,
 * post_info.is_branded_content=true, post_info.tto_invite_link.
 * upload_to_draft=true ignores other post_info, so drafts cannot attach.
 */
@Component
@Slf4j
public class TkTiktokBusinessApiClient {

    public static final String PROVIDER = "TIKTOK_BUSINESS";
    public static final String TCM_PROVIDER = "TIKTOK_TTO_TCM";
    public static final String DEFAULT_URL_PROPERTY_DOMAIN = "https://tkpublish.fnn.net.cn";
    public static final String DEFAULT_OSS_ORIGIN = "tk-video-create.oss-cn-beijing.aliyuncs.com";

    static final String TOKEN_URL = "https://business-api.tiktok.com/open_api/v1.3/tt_user/oauth2/token/";
    static final String REFRESH_URL = "https://business-api.tiktok.com/open_api/v1.3/tt_user/oauth2/refresh_token/";
    static final String REVOKE_URL = "https://business-api.tiktok.com/open_api/v1.3/tt_user/oauth2/revoke/";
    static final String BUSINESS_GET_URL = "https://business-api.tiktok.com/open_api/v1.3/business/get/";
    static final String TCM_CAMPAIGN_URL = "https://business-api.tiktok.com/open_api/v1.3/tto/tcm/campaign/";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int TIMEOUT_MS = 20_000;

    @Resource
    private TkApiKeyConfigService configService;

    public boolean isConfigured() {
        return StrUtil.isAllNotBlank(getClientId(), getClientSecret(), getRedirectUri(), getAuthorizeUrl());
    }

    public String getClientId() {
        return configService.getValue(PROVIDER, "client-id");
    }

    public String getClientSecret() {
        return configService.getValue(PROVIDER, "client-secret");
    }

    public String getRedirectUri() {
        return configService.getValue(PROVIDER, "redirect-uri");
    }

    public String getAuthorizeUrl() {
        return configService.getValue(PROVIDER, "authorize-url");
    }

    public String getDefaultScopes() {
        return configService.getValueOrDefault(PROVIDER, "default-scopes",
                "user.info.basic,user.info.username,user.info.profile,user.info.stats,video.publish,video.upload");
    }

    public String getUrlPropertyDomain() {
        return configService.getValueOrDefault(PROVIDER, "url-property-domain", DEFAULT_URL_PROPERTY_DOMAIN);
    }

    public String getUrlPropertyOssOrigin() {
        return configService.getValueOrDefault(PROVIDER, "url-property-oss-origin", DEFAULT_OSS_ORIGIN);
    }

    public String getConfiguredTcmAccountId() {
        return configService.getValue(TCM_PROVIDER, "tto-tcm-account-id");
    }

    public String getConfiguredTcmAccessToken() {
        return configService.getValue(TCM_PROVIDER, "access-token");
    }

    public String missingConfigReason() {
        if (StrUtil.isBlank(getClientId()) || StrUtil.isBlank(getClientSecret())) {
            return "请先配置 TIKTOK_BUSINESS/client-id、client-secret（商务开发者应用，勿填写 Content Posting 的 TIKTOK/client-key）";
        }
        if (StrUtil.isBlank(getRedirectUri())) {
            return "请先配置 TIKTOK_BUSINESS/redirect-uri，且必须与商务后台当前激活的 TikTok account holder redirect URL 完全一致";
        }
        if (StrUtil.isBlank(getAuthorizeUrl())) {
            return "请先从商务开发者后台复制官方 TikTok account holder authorization URL 到 TIKTOK_BUSINESS/authorize-url，不要使用 www.tiktok.com/v2/auth/authorize/";
        }
        return "请先完成 TIKTOK_BUSINESS 商务发布授权配置";
    }

    public JsonNode exchangeAuthCode(String authCode, String redirectUri) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_id", getClientId());
        body.put("client_secret", getClientSecret());
        body.put("grant_type", "authorization_code");
        body.put("auth_code", authCode);
        body.put("redirect_uri", StrUtil.blankToDefault(redirectUri, getRedirectUri()));
        log.info("[exchangeAuthCode][redirectUri({}) authCodeLength({})]", body.get("redirect_uri"), StrUtil.length(authCode));
        return postJson(TOKEN_URL, null, body);
    }

    public TokenRefreshResult refreshAccessToken(String refreshToken) {
        if (StrUtil.isBlank(refreshToken)) {
            return TokenRefreshResult.failure("refresh_token_missing", "账号缺少 Refresh Token");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_id", getClientId());
        body.put("client_secret", getClientSecret());
        body.put("grant_type", "refresh_token");
        body.put("refresh_token", refreshToken);
        return parseTokenRefresh(postJson(REFRESH_URL, null, body));
    }

    public void revokeAccessToken(String accessToken) {
        if (StrUtil.isBlank(accessToken)) {
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_id", getClientId());
        body.put("client_secret", getClientSecret());
        body.put("access_token", accessToken);
        postJson(REVOKE_URL, null, body);
    }

    public UserInfo queryUserInfo(String accessToken, String openId) {
        if (StrUtil.hasBlank(accessToken, openId)) {
            return UserInfo.unavailable();
        }
        try {
            String url = BUSINESS_GET_URL + "?business_id=" + encode(openId)
                    + "&fields=" + encode("[\"display_name\",\"username\",\"profile_image\",\"followers_count\"]");
            return parseUserInfo(getJson(url, accessToken));
        } catch (Exception ex) {
            log.info("[queryUserInfo][business get skipped, errorType({})]", ex.getClass().getSimpleName());
            return UserInfo.unavailable();
        }
    }

    public JsonNode listTcmCampaigns(String accessToken, String ttoTcmAccountId) {
        if (StrUtil.hasBlank(accessToken, ttoTcmAccountId)) {
            throw new IllegalStateException("缺少 TTO TCM Access-Token 或 tto_tcm_account_id，无法调用 /tto/tcm/campaign/");
        }
        String url = TCM_CAMPAIGN_URL + "?tto_tcm_account_id=" + encode(ttoTcmAccountId);
        return getJson(url, accessToken);
    }

    static TokenRefreshResult parseTokenRefresh(JsonNode root) {
        if (isBusinessError(root)) {
            return TokenRefreshResult.failure(root.path("code").asText("error"),
                    StrUtil.blankToDefault(root.path("message").asText(null), "TikTok 商务 Token 刷新失败"));
        }
        JsonNode data = root.path("data");
        if (data.isMissingNode() || data.isNull() || data.isEmpty()) {
            data = root;
        }
        String accessToken = firstText(data, "access_token");
        if (StrUtil.isBlank(accessToken)) {
            return TokenRefreshResult.failure("invalid_response", "TikTok 商务 Token 刷新响应缺少 Access Token");
        }
        return new TokenRefreshResult(true, accessToken, firstText(data, "refresh_token"),
                firstLong(data, 86_400L, "expires_in"),
                firstLong(data, 31_536_000L, "refresh_token_expires_in", "refresh_expires_in"),
                firstText(data, "scope", "scopes"), firstText(data, "open_id"), null, null);
    }

    static UserInfo parseUserInfo(JsonNode root) {
        if (isBusinessError(root)) {
            return UserInfo.unavailable();
        }
        JsonNode data = root.path("data");
        return new UserInfo(true, firstText(data, "display_name", "displayName"),
                firstText(data, "username", "handle_name", "handleName"),
                firstText(data, "profile_image", "profileImage", "avatar_url", "avatarUrl"));
    }

    static boolean isBusinessError(JsonNode root) {
        if (root == null || root.isMissingNode()) {
            return true;
        }
        if (root.path("error").isTextual() && StrUtil.isNotBlank(root.path("error").asText(null))) {
            return true;
        }
        JsonNode code = root.path("code");
        return code.isNumber() && code.asInt() != 0;
    }

    static String firstText(JsonNode node, String... fieldNames) {
        for (String fieldName : fieldNames) {
            String value = node.path(fieldName).asText(null);
            if (StrUtil.isNotBlank(value)) {
                return value;
            }
        }
        return null;
    }

    static long firstLong(JsonNode node, long defaultValue, String... fieldNames) {
        for (String fieldName : fieldNames) {
            JsonNode value = node.path(fieldName);
            if (value.isNumber()) {
                return value.asLong();
            }
            if (StrUtil.isNotBlank(value.asText(null))) {
                return value.asLong(defaultValue);
            }
        }
        return defaultValue;
    }

    private JsonNode postJson(String url, String accessToken, Map<String, Object> payload) {
        return request("POST", url, accessToken, JsonUtils.toJsonString(payload));
    }

    private JsonNode getJson(String url, String accessToken) {
        return request("GET", url, accessToken, null);
    }

    private JsonNode request(String method, String url, String accessToken, String jsonBody) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/json");
            if (StrUtil.isNotBlank(accessToken)) {
                connection.setRequestProperty("Access-Token", accessToken);
            }
            if ("POST".equals(method)) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] bytes = StrUtil.blankToDefault(jsonBody, "{}").getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(bytes);
                }
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String body = read(stream);
            if (StrUtil.isBlank(body)) {
                throw new IllegalStateException("TikTok 商务接口无响应，HTTP " + status);
            }
            return MAPPER.readTree(body);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("TikTok 商务接口调用失败: " + ex.getMessage(), ex);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String read(InputStream stream) throws Exception {
        if (stream == null) {
            return "";
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = stream.read(buffer)) >= 0) {
            output.write(buffer, 0, read);
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(StrUtil.blankToDefault(value, ""), StandardCharsets.UTF_8);
    }

    @Data
    @AllArgsConstructor
    public static class TokenRefreshResult {
        private boolean success;
        private String accessToken;
        private String refreshToken;
        private Long accessTokenExpiresIn;
        private Long refreshTokenExpiresIn;
        private String scopes;
        private String openId;
        private String errorCode;
        private String failReason;

        static TokenRefreshResult failure(String errorCode, String failReason) {
            return new TokenRefreshResult(false, null, null, null, null, null, null, errorCode, failReason);
        }
    }

    @Data
    @AllArgsConstructor
    public static class UserInfo {
        private boolean success;
        private String displayName;
        private String username;
        private String avatarUrl;

        static UserInfo unavailable() {
            return new UserInfo(false, null, null, null);
        }
    }
}
