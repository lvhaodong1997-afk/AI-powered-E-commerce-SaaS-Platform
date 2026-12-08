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
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * TikTok API for Business (Organic) client. Host business-api.tiktok.com.
 * Do not reuse {@code TkTiktokApiClient.TOKEN_URL} or Content Posting form-urlencoded OAuth.
 *
 * Attach-at-publish is implemented in TkTiktokOneAttachService via
 * POST /open_api/v1.3/business/video/publish/. Never set upload_to_draft=true.
 * This path must not go to production until a normal viewer can tap Watch Now.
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

    // additional Business / TCM endpoints are declared with the new methods below.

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
        return listTcmCampaigns(accessToken, ttoTcmAccountId, null, null, 1, 5);
    }

    public static final String TCM_ACCESS_TOKEN_URL = "https://business-api.tiktok.com/open_api/v1.3/oauth2/access_token/";
    public static final String TCM_REVOKE_TOKEN_URL = "https://business-api.tiktok.com/open_api/v1.3/oauth2/revoke_token/";
    public static final String TCM_OAUTH_TCM_URL = "https://business-api.tiktok.com/open_api/v1.3/tto/oauth2/tcm/";
    static final String TOKEN_INFO_URL = "https://business-api.tiktok.com/open_api/v1.3/tt_user/token_info/get/";
    static final String CREATOR_JOIN_URL = "https://business-api.tiktok.com/open_api/v1.3/tto/creator/campaign/join/";
    static final String VIDEO_PUBLISH_URL = "https://business-api.tiktok.com/open_api/v1.3/business/video/publish/";
    static final String PHOTO_PUBLISH_URL = "https://business-api.tiktok.com/open_api/v1.3/business/photo/publish/";
    static final String PUBLISH_STATUS_URL = "https://business-api.tiktok.com/open_api/v1.3/business/publish/status/";
    static final String VIDEO_SETTINGS_URL = "https://business-api.tiktok.com/open_api/v1.3/business/video/settings/";
    static final String HASHTAG_SUGGESTION_URL = "https://business-api.tiktok.com/open_api/v1.3/business/hashtag/suggestion/";
    static final String PUBLISH_LOCATION_URL = "https://business-api.tiktok.com/open_api/v1.3/business/publish/location/";
    static final String VIDEO_LIST_URL = "https://business-api.tiktok.com/open_api/v1.3/business/video/list/";
    static final String COMMENT_LIST_URL = "https://business-api.tiktok.com/open_api/v1.3/business/comment/list/";
    static final String COMMENT_REPLY_LIST_URL = "https://business-api.tiktok.com/open_api/v1.3/business/comment/reply/list/";
    static final String COMMENT_CREATE_URL = "https://business-api.tiktok.com/open_api/v1.3/business/comment/create/";
    static final String COMMENT_REPLY_CREATE_URL = "https://business-api.tiktok.com/open_api/v1.3/business/comment/reply/create/";
    static final String COMMENT_LIKE_URL = "https://business-api.tiktok.com/open_api/v1.3/business/comment/like/";
    static final String COMMENT_HIDE_URL = "https://business-api.tiktok.com/open_api/v1.3/business/comment/hide/";
    static final String COMMENT_DELETE_URL = "https://business-api.tiktok.com/open_api/v1.3/business/comment/delete/";
    static final String COMMENT_IMAGE_UPLOAD_URL = "https://business-api.tiktok.com/open_api/v1.3/business/comment/image/upload/";
    static final String DISCOVERY_TRENDING_SEARCH_URL = "https://business-api.tiktok.com/open_api/v1.3/discovery/trending/search/";
    static final String DISCOVERY_SEARCH_KEYWORD_URL = "https://business-api.tiktok.com/open_api/v1.3/discovery/trending/search/keyword/";
    static final String POST_AUTHORIZE_SETTING_URL = "https://business-api.tiktok.com/open_api/v1.3/business/post/authorize/setting/";
    static final String POST_AUTHORIZE_URL = "https://business-api.tiktok.com/open_api/v1.3/business/post/authorize/";
    static final String POST_AUTHORIZE_STATUS_URL = "https://business-api.tiktok.com/open_api/v1.3/business/post/authorize/status/";
    static final String POST_AUTHORIZE_DELETE_URL = "https://business-api.tiktok.com/open_api/v1.3/business/post/authorize/delete/";
    static final String VIDEO_RECOMMEND_URL = "https://business-api.tiktok.com/open_api/v1.3/business/video/recommend/";
    static final String TCM_CAMPAIGN_LINK_URL = "https://business-api.tiktok.com/open_api/v1.3/tto/tcm/campaign/link/";
    static final String TCM_CAMPAIGN_LINK_STATUS_URL = "https://business-api.tiktok.com/open_api/v1.3/tto/tcm/campaign/link/status/";
    static final String CREATOR_VIDEO_LINK_URL = "https://business-api.tiktok.com/open_api/v1.3/tto/creator/campaign/video/link/";
    static final String CREATOR_LINK_REQUEST_GET_URL = "https://business-api.tiktok.com/open_api/v1.3/tto/creator/link/request/get/";
    static final String CREATOR_LINK_REQUEST_CONFIRM_URL = "https://business-api.tiktok.com/open_api/v1.3/tto/creator/link/request/confirm/";
    public static final String REGISTERED_BUSINESS_CALLBACK = "https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-business-auth/callback/";
    public static final String REGISTERED_TCM_CALLBACK = "https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-tto-tcm-auth/callback";

    public boolean isTcmAuthConfigured() {
        return StrUtil.isAllNotBlank(getTcmAppId(), getTcmSecret(), getTcmRedirectUri(), getTcmAuthorizeUrl());
    }

    public String getTcmAppId() {
        return configService.getValue(TCM_PROVIDER, "app-id");
    }

    public String getTcmSecret() {
        return configService.getValue(TCM_PROVIDER, "secret");
    }

    public String getTcmRedirectUri() {
        String value = configService.getValue(TCM_PROVIDER, "redirect-uri");
        return StrUtil.blankToDefault(value, REGISTERED_TCM_CALLBACK);
    }

    public String getTcmAuthorizeUrl() {
        return configService.getValue(TCM_PROVIDER, "authorize-url");
    }

    public String missingTcmConfigReason() {
        if (StrUtil.isBlank(getTcmAppId()) || StrUtil.isBlank(getTcmSecret())) {
            return "请先配置 TIKTOK_TTO_TCM/app-id、secret（品牌 TCM 授权用的开发者应用凭证，勿填写 Content Posting 或直接复用未确认的 Business Organic 密钥）";
        }
        if (StrUtil.isBlank(configService.getValue(TCM_PROVIDER, "redirect-uri"))) {
            return "请将 TIKTOK_TTO_TCM/redirect-uri 配成已登记地址 " + REGISTERED_TCM_CALLBACK + "（无末尾斜杠）";
        }
        if (StrUtil.isBlank(getTcmAuthorizeUrl())) {
            return "请从商务开发者后台复制官方 Advertiser authorization URL 到 TIKTOK_TTO_TCM/authorize-url，不要使用 Symphony v2.0 或 www.tiktok.com/v2/auth/authorize/";
        }
        return "请先完成 TIKTOK_TTO_TCM 品牌 TCM 授权配置";
    }

    public JsonNode exchangeTcmAuthCode(String authCode) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app_id", getTcmAppId());
        body.put("secret", getTcmSecret());
        body.put("auth_code", authCode);
        log.info("[exchangeTcmAuthCode][redirectUri({}) authCodeLength({})]", getTcmRedirectUri(), StrUtil.length(authCode));
        return postJson(TCM_ACCESS_TOKEN_URL, null, body);
    }

    public JsonNode listAuthorizedTcmAccounts(String accessToken) {
        String url = TCM_OAUTH_TCM_URL + "?app_id=" + encode(getTcmAppId()) + "&secret=" + encode(getTcmSecret());
        return getJson(url, accessToken);
    }

    public void revokeTcmAccessToken(String accessToken) {
        if (StrUtil.isBlank(accessToken)) {
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app_id", getTcmAppId());
        body.put("secret", getTcmSecret());
        body.put("access_token", accessToken);
        postJson(TCM_REVOKE_TOKEN_URL, null, body);
    }

    public JsonNode listTcmCampaigns(String accessToken, String ttoTcmAccountId, java.util.Collection<String> campaignIds,
                                     String campaignType, Integer page, Integer pageSize) {
        if (StrUtil.hasBlank(accessToken, ttoTcmAccountId)) {
            throw new IllegalStateException("缺少 TTO TCM Access-Token 或 tto_tcm_account_id，无法调用 /tto/tcm/campaign/");
        }
        int safePage = page == null || page < 1 ? 1 : page;
        int safeSize = pageSize == null ? 5 : Math.min(5, Math.max(1, pageSize));
        StringBuilder url = new StringBuilder(TCM_CAMPAIGN_URL)
                .append("?tto_tcm_account_id=").append(encode(ttoTcmAccountId))
                .append("&page=").append(safePage)
                .append("&page_size=").append(safeSize);
        if (StrUtil.isNotBlank(campaignType)) {
            url.append("&campaign_type=").append(encode(campaignType));
        }
        if (campaignIds != null && !campaignIds.isEmpty()) {
            url.append("&campaign_ids=").append(encode(JsonUtils.toJsonString(campaignIds)));
        }
        return getJson(url.toString(), accessToken);
    }

    public JsonNode getTokenInfo(String accessToken) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("access_token", accessToken);
        body.put("app_id", getClientId());
        return postJson(TOKEN_INFO_URL, null, body);
    }

    public JsonNode getTcmAnchor(String accessToken, String ttoTcmAccountId, String anchorId) {
        return getJson("https://business-api.tiktok.com/open_api/v1.3/tto/tcm/anchor/get/"
                + "?tto_tcm_account_id=" + encode(ttoTcmAccountId)
                + "&anchor_ids=" + encode(JsonUtils.toJsonString(Collections.singletonList(anchorId))), accessToken);
    }

    public JsonNode joinCreatorCampaign(String accessToken, Map<String, Object> body) {
        return postJson(CREATOR_JOIN_URL, accessToken, body);
    }

    public JsonNode publishBrandedVideo(String accessToken, Map<String, Object> body) {
        cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules.assertNoDraftFlag(body);
        if (body.containsKey("upload_to_draft") || (body.get("post_info") instanceof Map
                && ((Map<?, ?>) body.get("post_info")).containsKey("upload_to_draft"))) {
            throw new IllegalStateException("发布并挂载不得包含 upload_to_draft");
        }
        return postJson(VIDEO_PUBLISH_URL, accessToken, body);
    }

    public JsonNode getPublishStatus(String accessToken, String openId, String shareId) {
        String url = PUBLISH_STATUS_URL + "?business_id=" + encode(openId) + "&publish_id=" + encode(shareId);
        return getJson(url, accessToken);
    }

    public JsonNode brandLinkVideo(String accessToken, Map<String, Object> body) {
        return postJson(TCM_CAMPAIGN_LINK_URL, accessToken, body);
    }

    public JsonNode brandLinkStatus(String accessToken, String ttoTcmAccountId, String campaignId,
                                    String handleName, Integer page, Integer pageSize) {
        StringBuilder url = new StringBuilder(TCM_CAMPAIGN_LINK_STATUS_URL)
                .append("?tto_tcm_account_id=").append(encode(ttoTcmAccountId));
        if (StrUtil.isNotBlank(campaignId)) {
            url.append("&campaign_ids=").append(encode("[\"" + campaignId + "\"]"));
        }
        if (StrUtil.isNotBlank(handleName)) {
            url.append("&handle_names=").append(encode("[\"" + handleName + "\"]"));
        }
        url.append("&page=").append(page == null || page < 1 ? 1 : page);
        url.append("&page_size=").append(pageSize == null ? 10 : Math.min(50, Math.max(1, pageSize)));
        return getJson(url.toString(), accessToken);
    }

    public JsonNode creatorLinkVideo(String accessToken, Map<String, Object> body) {
        return postJson(CREATOR_VIDEO_LINK_URL, accessToken, body);
    }

    public JsonNode creatorLinkRequests(String accessToken, String openId, String inviteLink) {
        String url = CREATOR_LINK_REQUEST_GET_URL + "?creator_id=" + encode(openId)
                + "&tto_invite_link=" + encode(inviteLink);
        return getJson(url, accessToken);
    }

    public JsonNode creatorConfirmLink(String accessToken, Map<String, Object> body) {
        return postJson(CREATOR_LINK_REQUEST_CONFIRM_URL, accessToken, body);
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

    public static boolean isBusinessError(JsonNode root) {
        if (root == null || root.isMissingNode()) {
            return true;
        }
        if (root.path("error").isTextual() && StrUtil.isNotBlank(root.path("error").asText(null))) {
            return true;
        }
        JsonNode code = root.path("code");
        return code.isNumber() && code.asInt() != 0;
    }

    public static String firstText(JsonNode node, String... fieldNames) {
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

    public JsonNode getBusiness(String accessToken, Map<String, String> query) {
        return getJson(buildQueryUrl(BUSINESS_GET_URL, query), accessToken);
    }

    public JsonNode publishOrganicVideo(String accessToken, Map<String, Object> body) {
        TkTiktokBusinessOrganicPublishRules.assertNoBrandedOrInviteFields(body);
        return postJson(VIDEO_PUBLISH_URL, accessToken, body);
    }

    public JsonNode publishPhoto(String accessToken, Map<String, Object> body) {
        TkTiktokBusinessOrganicPublishRules.assertNoBrandedOrInviteFields(body);
        return postJson(PHOTO_PUBLISH_URL, accessToken, body);
    }

    public JsonNode getVideoSettings(String accessToken, String openId) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("business_id", openId);
        return getJson(buildQueryUrl(VIDEO_SETTINGS_URL, query), accessToken);
    }

    public JsonNode getHashtagSuggestion(String accessToken, String openId, String keyword, String language) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("business_id", openId);
        query.put("keyword", keyword);
        if (StrUtil.isNotBlank(language)) {
            query.put("language", language);
        }
        return getJson(buildQueryUrl(HASHTAG_SUGGESTION_URL, query), accessToken);
    }

    public JsonNode getPublishLocations(String accessToken, String openId, String searchQuery) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("business_id", openId);
        query.put("search_query", searchQuery);
        return getJson(buildQueryUrl(PUBLISH_LOCATION_URL, query), accessToken);
    }

    public JsonNode listVideos(String accessToken, Map<String, String> query) {
        return getJson(buildQueryUrl(VIDEO_LIST_URL, query), accessToken);
    }

    public JsonNode listComments(String accessToken, Map<String, String> query) {
        return getJson(buildQueryUrl(COMMENT_LIST_URL, query), accessToken);
    }

    public JsonNode listCommentReplies(String accessToken, Map<String, String> query) {
        return getJson(buildQueryUrl(COMMENT_REPLY_LIST_URL, query), accessToken);
    }

    public JsonNode createComment(String accessToken, Map<String, Object> body) {
        return postJson(COMMENT_CREATE_URL, accessToken, body);
    }

    public JsonNode createCommentReply(String accessToken, Map<String, Object> body) {
        return postJson(COMMENT_REPLY_CREATE_URL, accessToken, body);
    }

    public JsonNode likeComment(String accessToken, Map<String, Object> body) {
        return postJson(COMMENT_LIKE_URL, accessToken, body);
    }

    public JsonNode hideComment(String accessToken, Map<String, Object> body) {
        return postJson(COMMENT_HIDE_URL, accessToken, body);
    }

    public JsonNode deleteComment(String accessToken, Map<String, Object> body) {
        return postJson(COMMENT_DELETE_URL, accessToken, body);
    }

    public JsonNode uploadCommentImage(String accessToken, byte[] imageBytes, String filename, String contentType) {
        return postMultipart(COMMENT_IMAGE_UPLOAD_URL, accessToken, "image_file", imageBytes, filename, contentType);
    }

    public JsonNode getTrendingSearch(String accessToken, String openId, Boolean personalized) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("business_id", openId);
        if (personalized != null) {
            query.put("is_personalized", Boolean.toString(personalized));
        }
        return getJson(buildQueryUrl(DISCOVERY_TRENDING_SEARCH_URL, query), accessToken);
    }

    public JsonNode getRecommendedSearchKeywords(String accessToken, String openId, String query, Boolean personalized) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("business_id", openId);
        params.put("query", query);
        if (personalized != null) {
            params.put("is_personalized", Boolean.toString(personalized));
        }
        return getJson(buildQueryUrl(DISCOVERY_SEARCH_KEYWORD_URL, params), accessToken);
    }

    public JsonNode updatePostAuthorizeSetting(String accessToken, Map<String, Object> body) {
        return postJson(POST_AUTHORIZE_SETTING_URL, accessToken, body);
    }

    public JsonNode createPostAuthorize(String accessToken, Map<String, Object> body) {
        return postJson(POST_AUTHORIZE_URL, accessToken, body);
    }

    public JsonNode getPostAuthorizeStatus(String accessToken, String openId, String itemId) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("business_id", openId);
        query.put("item_id", itemId);
        return getJson(buildQueryUrl(POST_AUTHORIZE_STATUS_URL, query), accessToken);
    }

    public JsonNode deletePostAuthorize(String accessToken, Map<String, Object> body) {
        return postJson(POST_AUTHORIZE_DELETE_URL, accessToken, body);
    }

    public JsonNode recommendVideos(String accessToken, Map<String, String> query) {
        return getJson(buildQueryUrl(VIDEO_RECOMMEND_URL, query), accessToken);
    }

    static String buildQueryUrl(String base, Map<String, String> query) {
        if (query == null || query.isEmpty()) {
            return base;
        }
        StringBuilder url = new StringBuilder(base);
        boolean first = !base.contains("?");
        for (Map.Entry<String, String> entry : query.entrySet()) {
            if (StrUtil.isBlank(entry.getKey()) || entry.getValue() == null) {
                continue;
            }
            url.append(first ? "?" : "&");
            first = false;
            url.append(encode(entry.getKey())).append("=").append(encode(entry.getValue()));
        }
        return url.toString();
    }

    private JsonNode postMultipart(String url, String accessToken, String fieldName, byte[] fileBytes,
                                   String filename, String contentType) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new IllegalArgumentException("上传文件不能为空");
        }
        String boundary = "----TkBizCenter" + System.currentTimeMillis();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setDoOutput(true);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            if (StrUtil.isNotBlank(accessToken)) {
                connection.setRequestProperty("Access-Token", accessToken);
            }
            String safeName = StrUtil.blankToDefault(filename, "image.jpg");
            String mime = StrUtil.blankToDefault(contentType, "application/octet-stream");
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            String header = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + safeName + "\"\r\n"
                    + "Content-Type: " + mime + "\r\n\r\n";
            buffer.write(header.getBytes(StandardCharsets.UTF_8));
            buffer.write(fileBytes);
            buffer.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            byte[] body = buffer.toByteArray();
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String response = read(stream);
            if (StrUtil.isBlank(response)) {
                throw new IllegalStateException("TikTok 商务接口无响应，HTTP " + status);
            }
            return MAPPER.readTree(response);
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

    private JsonNode postJson(String url, String accessToken, Map<String, Object> payload) {
        return request("POST", url, accessToken, JsonUtils.toJsonString(payload));
    }

    private JsonNode getJson(String url, String accessToken) {
        return request("GET", url, accessToken, null);
    }

    HttpURLConnection openConnection(String url) throws IOException {
        return (HttpURLConnection) URI.create(url).toURL().openConnection();
    }

    private JsonNode request(String method, String url, String accessToken, String jsonBody) {
        HttpURLConnection connection = null;
        try {
            connection = openConnection(url);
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
