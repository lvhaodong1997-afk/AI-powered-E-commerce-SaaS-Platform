package cn.iocoder.yudao.module.tk.service.tiktokone;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessApiClient;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Helpers for Business Organic attach-at-publish.
 * Never sets upload_to_draft / is_draft — drafts ignore other post_info, so they cannot attach.
 */
public final class TkTiktokOneAttachRules {

    public static final String REGISTERED_BUSINESS_CALLBACK =
            "https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-business-auth/callback/";
    public static final String REGISTERED_TCM_CALLBACK =
            "https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-tto-tcm-auth/callback";
    public static final String DEFAULT_PRIVACY_LEVEL = "PUBLIC_TO_EVERYONE";
    public static final int RATE_LIMIT_PER_MINUTE = 6;
    public static final int RATE_LIMIT_PER_DAY = 15;

    private TkTiktokOneAttachRules() {
    }

    public static String requireVerifiedVideoUrl(String url, String propertyDomain) {
        if (StrUtil.isBlank(url)) {
            throw new IllegalArgumentException("发布并挂载需要已通过 Business URL property 验证的 video_url");
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (Exception ex) {
            throw new IllegalArgumentException("video_url 不是合法 URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getPort() != -1
                || uri.getRawUserInfo() != null || StrUtil.isBlank(uri.getHost())
                || StrUtil.isBlank(uri.getPath()) || "/".equals(uri.getPath())) {
            throw new IllegalArgumentException("video_url 必须是已验证域名上的 HTTPS 视频地址");
        }
        String expectedHost = hostOf(StrUtil.blankToDefault(propertyDomain,
                TkTiktokBusinessApiClient.DEFAULT_URL_PROPERTY_DOMAIN));
        String actualHost = uri.getHost().toLowerCase(Locale.ROOT);
        if (!expectedHost.equals(actualHost)) {
            throw new IllegalArgumentException("video_url 必须位于已验证的 Business URL property 域名 "
                    + expectedHost + "（bucket tk-video-create），当前是 " + actualHost
                    + "。不要使用 Content Posting verified-pull-domain，也不要把未验证的 OSS 源站当作默认发布地址");
        }
        return uri.toString();
    }

    public static String hostOf(String domainOrUrl) {
        String value = StrUtil.blankToDefault(domainOrUrl, "").trim();
        if (value.contains("://")) {
            return URI.create(value).getHost().toLowerCase(Locale.ROOT);
        }
        return value.toLowerCase(Locale.ROOT);
    }

    public static Map<String, Object> attachPublishBody(String openId, String videoUrl, String inviteLink,
                                                        String caption, String privacyLevel) {
        if (StrUtil.hasBlank(openId, videoUrl, inviteLink)) {
            throw new IllegalArgumentException("发布并挂载需要 business_id、已验证 video_url 和官方 tto_invite_link");
        }
        Map<String, Object> postInfo = new LinkedHashMap<>();
        postInfo.put("is_brand_organic", Boolean.FALSE);
        postInfo.put("is_branded_content", Boolean.TRUE);
        postInfo.put("tto_invite_link", inviteLink);
        if (StrUtil.isNotBlank(caption)) {
            postInfo.put("caption", caption.trim());
        }
        postInfo.put("privacy_level", StrUtil.blankToDefault(privacyLevel, DEFAULT_PRIVACY_LEVEL).trim());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", openId);
        body.put("video_url", videoUrl);
        body.put("post_info", postInfo);
        assertNoDraftFlag(body);
        return Collections.unmodifiableMap(body);
    }

    public static Map<String, Object> joinBody(String openId, String inviteLink) {
        if (StrUtil.hasBlank(openId, inviteLink)) {
            throw new IllegalArgumentException("加入项目需要达人 open_id（creator_id）和官方 tto_invite_link");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("creator_id", openId);
        body.put("tto_invite_link", inviteLink);
        return Collections.unmodifiableMap(body);
    }

    public static void assertNoDraftFlag(Map<String, Object> body) {
        if (body == null) {
            return;
        }
        if (isTruthy(body.get("upload_to_draft")) || isTruthy(body.get("is_draft"))) {
            throw new IllegalStateException("发布并挂载不得设置 upload_to_draft/is_draft，草稿会忽略 post_info 导致无法挂载");
        }
        Object postInfo = body.get("post_info");
        if (postInfo instanceof Map) {
            Map<?, ?> info = (Map<?, ?>) postInfo;
            if (isTruthy(info.get("upload_to_draft")) || isTruthy(info.get("is_draft"))) {
                throw new IllegalStateException("发布并挂载不得设置 upload_to_draft/is_draft，草稿会忽略 post_info 导致无法挂载");
            }
        }
    }

    public static boolean looksAlreadyJoined(String code, String message) {
        String text = (StrUtil.blankToDefault(code, "") + " " + StrUtil.blankToDefault(message, "")).toLowerCase(Locale.ROOT);
        return text.contains("already") && (text.contains("join") || text.contains("joined")
                || text.contains("participat") || text.contains("associated"));
    }

    public static boolean hasPublishScope(String scopes) {
        return hasScope(scopes, "video.publish");
    }

    public static boolean hasScope(String scopes, String expected) {
        if (StrUtil.isBlank(scopes)) {
            return false;
        }
        String text = scopes.toLowerCase(Locale.ROOT).replace(' ', ',');
        for (String part : text.split("[,\\[\\]\"]+")) {
            if (expected.equals(part.trim()) || expected.replace('.', '_').equals(part.trim())) {
                return true;
            }
        }
        return false;
    }


    /**
     * If the URL is already on the verified property host, keep it.
     * If it is the documented same-bucket OSS origin, rewrite the host to the public property domain.
     * Other hosts are returned unchanged so {@link #requireVerifiedVideoUrl} can reject them.
     */
    public static String preferPropertyDomain(String url, String propertyDomain, String ossOrigin) {
        if (StrUtil.isBlank(url)) {
            return url;
        }
        URI uri = URI.create(url.trim());
        String actualHost = StrUtil.blankToDefault(uri.getHost(), "").toLowerCase(Locale.ROOT);
        String propertyHost = hostOf(propertyDomain);
        String ossHost = hostOf(StrUtil.blankToDefault(ossOrigin, TkTiktokBusinessApiClient.DEFAULT_OSS_ORIGIN));
        if (actualHost.equals(propertyHost) || !actualHost.equals(ossHost) || StrUtil.isBlank(propertyHost)) {
            return uri.toString();
        }
        String path = StrUtil.blankToDefault(uri.getRawPath(), "");
        String query = uri.getRawQuery();
        return "https://" + propertyHost + path + (StrUtil.isBlank(query) ? "" : "?" + query);
    }

    private static boolean isTruthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return "true".equalsIgnoreCase(String.valueOf(value).trim()) || "1".equals(String.valueOf(value).trim());
    }
}
