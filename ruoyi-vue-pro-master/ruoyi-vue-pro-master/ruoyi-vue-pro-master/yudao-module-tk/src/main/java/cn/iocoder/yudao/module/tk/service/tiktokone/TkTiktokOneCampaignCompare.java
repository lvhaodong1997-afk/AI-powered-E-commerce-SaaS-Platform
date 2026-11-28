package cn.iocoder.yudao.module.tk.service.tiktokone;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Value;

import java.net.URI;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Compares official /tto/tcm/campaign/ invite links with a reference (default: the project QR short link).
 * Never reports equality unless a campaign payload was actually supplied.
 */
public final class TkTiktokOneCampaignCompare {

    private TkTiktokOneCampaignCompare() {
    }

    public static Result compare(JsonNode campaignPayload, String referenceLink) {
        String resolvedReference = StrUtil.blankToDefault(referenceLink, TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK);
        ReferenceIds reference = ReferenceIds.from(resolvedReference);
        if (campaignPayload == null || campaignPayload.isMissingNode() || campaignPayload.isNull()) {
            return Result.notCompared(resolvedReference, reference,
                    "未提供 /tto/tcm/campaign/ 响应，不能断言项目二维码短链等于官方 tto_invite_link");
        }
        List<CampaignInvite> campaigns = extractCampaigns(campaignPayload);
        if (campaigns.isEmpty()) {
            return Result.compared(resolvedReference, reference, campaigns, false,
                    "已读取 campaign 响应，但未解析到 invite_link / tto_invite_link / campaign_id，不能视为同一条链接");
        }
        boolean anyMatch = false;
        for (CampaignInvite campaign : campaigns) {
            campaign.matchReasons.addAll(matchReasons(campaign, reference));
            if (!campaign.matchReasons.isEmpty()) {
                anyMatch = true;
            }
        }
        String summary = anyMatch
                ? "官方 campaign 响应中的部分字段与参考短链或其已知 ID 有重合；仍需人工确认是否可作为 tto_invite_link"
                : "已比对官方 campaign 响应与参考短链，未发现 URL 或 campaign ID 重合，不能视为同一条链接";
        return Result.compared(resolvedReference, reference, campaigns, anyMatch, summary);
    }

    static List<CampaignInvite> extractCampaigns(JsonNode root) {
        List<CampaignInvite> campaigns = new ArrayList<>();
        collect(root, campaigns);
        return campaigns;
    }

    private static void collect(JsonNode node, List<CampaignInvite> campaigns) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return;
        }
        if (node.isArray()) {
            for (JsonNode child : node) {
                collect(child, campaigns);
            }
            return;
        }
        if (!node.isObject()) {
            return;
        }
        String invite = firstText(node, "tto_invite_link", "invite_link", "invitation_link",
                "campaign_invite_link", "brand_invite_link", "share_link");
        String campaignId = firstText(node, "campaign_id", "campaignId", "campaignID");
        String partnerCampaignId = firstText(node, "partner_campaign_id", "partnerCampaignId", "partnerCampaignID");
        String name = firstText(node, "campaign_name", "name", "title");
        String type = firstText(node, "campaign_type", "campaignType");
        if (StrUtil.isNotBlank(invite) || StrUtil.isNotBlank(campaignId) || StrUtil.isNotBlank(partnerCampaignId)) {
            campaigns.add(new CampaignInvite(invite, campaignId, partnerCampaignId, name, type, new ArrayList<>()));
        }
        Iterator<JsonNode> elements = node.elements();
        while (elements.hasNext()) {
            collect(elements.next(), campaigns);
        }
    }

    private static List<String> matchReasons(CampaignInvite campaign, ReferenceIds reference) {
        List<String> reasons = new ArrayList<>();
        String invite = StrUtil.blankToDefault(campaign.inviteLink, "");
        String normalizedInvite = normalizeUrl(invite);
        if (StrUtil.isNotBlank(normalizedInvite) && normalizedInvite.equals(normalizeUrl(reference.link))) {
            reasons.add("EXACT_URL");
        }
        if (StrUtil.isNotBlank(reference.shortCode) && containsIgnoreCase(invite, reference.shortCode)) {
            reasons.add("CONTAINS_SHORT_CODE");
        }
        if (idsEqual(campaign.campaignId, reference.campaignId)
                || containsIgnoreCase(invite, reference.campaignId)) {
            reasons.add("CAMPAIGN_ID");
        }
        if (idsEqual(campaign.partnerCampaignId, reference.partnerCampaignId)
                || containsIgnoreCase(invite, reference.partnerCampaignId)) {
            reasons.add("PARTNER_CAMPAIGN_ID");
        }
        if (StrUtil.isNotBlank(reference.aioCode) && containsIgnoreCase(invite, reference.aioCode)) {
            reasons.add("AIO_CODE");
        }
        return reasons;
    }

    private static boolean idsEqual(String left, String right) {
        return StrUtil.isAllNotBlank(left, right) && left.equals(right);
    }

    private static boolean containsIgnoreCase(String haystack, String needle) {
        return StrUtil.isAllNotBlank(haystack, needle)
                && haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    private static String normalizeUrl(String url) {
        if (StrUtil.isBlank(url)) {
            return "";
        }
        try {
            URI uri = URI.create(url.trim());
            String path = StrUtil.blankToDefault(uri.getRawPath(), "/");
            if (path.length() > 1 && path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            return (uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT)) + path;
        } catch (Exception ex) {
            return url.trim();
        }
    }

    private static String firstText(JsonNode node, String... names) {
        for (String name : names) {
            String value = node.path(name).asText(null);
            if (StrUtil.isNotBlank(value)) {
                return value.trim();
            }
        }
        return null;
    }

    @Value
    public static class ReferenceIds {
        String link;
        String shortCode;
        String campaignId;
        String partnerCampaignId;
        String aioCode;

        static ReferenceIds from(String link) {
            String shortCode = null;
            try {
                URI uri = URI.create(link.trim());
                String path = StrUtil.blankToDefault(uri.getRawPath(), "");
                if (path.startsWith("/t/")) {
                    shortCode = path.substring(3);
                    if (shortCode.endsWith("/")) {
                        shortCode = shortCode.substring(0, shortCode.length() - 1);
                    }
                }
            } catch (Exception ignored) {
                // keep shortCode null
            }
            boolean defaultShortLink = TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK.equals(link)
                    || (shortCode != null && TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK.contains(shortCode));
            return new ReferenceIds(link, shortCode,
                    defaultShortLink ? TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_CAMPAIGN_ID : null,
                    defaultShortLink ? TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_PARTNER_CAMPAIGN_ID : null,
                    defaultShortLink ? TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_AIO_CODE : null);
        }
    }

    @Value
    public static class CampaignInvite {
        String inviteLink;
        String campaignId;
        String partnerCampaignId;
        String campaignName;
        String campaignType;
        List<String> matchReasons;
    }

    @Value
    public static class Result {
        boolean compared;
        boolean anyOverlap;
        boolean claimedEqual;
        String referenceLink;
        ReferenceIds reference;
        List<CampaignInvite> campaigns;
        String summary;
        Set<String> caveats;

        public Result withSummary(String nextSummary) {
            return new Result(compared, anyOverlap, claimedEqual, referenceLink, reference, campaigns,
                    nextSummary, caveats);
        }

        static Result notCompared(String referenceLink, ReferenceIds reference, String summary) {
            Set<String> caveats = new LinkedHashSet<>();
            caveats.add("项目二维码短链只被证明能打开项目详情，不能在缺少官方 campaign 响应时当作 tto_invite_link。");
            return new Result(false, false, false, referenceLink, reference, List.of(), summary, caveats);
        }

        static Result compared(String referenceLink, ReferenceIds reference, List<CampaignInvite> campaigns,
                               boolean anyOverlap, String summary) {
            Set<String> caveats = new LinkedHashSet<>();
            caveats.add("即使字段有重合，也不自动把短链或邀请链接判定为同一个 tto_invite_link，需人工确认后再用于发布挂载。");
            return new Result(true, anyOverlap, false, referenceLink, reference, campaigns, summary, caveats);
        }
    }
}
