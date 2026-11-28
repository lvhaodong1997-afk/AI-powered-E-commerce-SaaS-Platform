package cn.iocoder.yudao.module.tk.service.tiktokone;

import cn.hutool.core.util.StrUtil;

import java.net.URI;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class TkTiktokOneInviteLinkRules {

    public static final String DEFAULT_REFERENCE_SHORT_LINK = "https://www.tiktok.com/t/ZS9Pn7H4vtKmB-vLwqa/";
    public static final String DEFAULT_REFERENCE_CAMPAIGN_ID = "7712041452847529997";
    public static final String DEFAULT_REFERENCE_PARTNER_CAMPAIGN_ID = "7712051078573752328";
    public static final String DEFAULT_REFERENCE_AIO_CODE = "6b0a03c32d4dc015";

    private static final Set<String> HOSTS = new LinkedHashSet<>(Arrays.asList(
            "tiktok.com", "www.tiktok.com", "ads.tiktok.com", "creatormarketplace.tiktok.com",
            "tto.tiktok.com", "vm.tiktok.com", "vt.tiktok.com"));
    private static final Pattern CAMPAIGN_ID = Pattern.compile("^[A-Za-z0-9:_-]{1,64}$");

    private TkTiktokOneInviteLinkRules() {
    }

    public static String requireOfficialInviteLink(String url) {
        URI uri = parseHttps(url);
        String host = StrUtil.blankToDefault(uri.getHost(), "").toLowerCase(Locale.ROOT);
        if (!HOSTS.contains(host)) {
            throw new IllegalArgumentException("请输入 TikTok 官方 HTTPS 邀请链接");
        }
        return uri.toString();
    }

    public static String normalizeCampaignId(String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        String trimmed = value.trim();
        if (!CAMPAIGN_ID.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("campaign ID 格式无效");
        }
        return trimmed;
    }

    public static URI parseHttps(String url) {
        if (StrUtil.isBlank(url)) {
            throw new IllegalArgumentException("链接不能为空");
        }
        URI uri = URI.create(url.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getPort() != -1
                || uri.getRawUserInfo() != null || StrUtil.isBlank(uri.getHost())) {
            throw new IllegalArgumentException("请输入 TikTok 官方 HTTPS 邀请链接");
        }
        return uri;
    }
}
