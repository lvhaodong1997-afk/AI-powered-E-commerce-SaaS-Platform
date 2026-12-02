package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Business Organic 纯发布（不挂载 TTO）。
 * 官方现行要求：图文与视频的 post_info.is_brand_organic、post_info.is_branded_content 均为 Required。
 * 纯发布固定传 false，不传 tto_invite_link，也不要把这两个字段设为 true。
 * 视频文档对 post_info 仍写“可为空对象 {}”，但字段表已标 Required，线上也会因缺字段拒绝。
 * tto_invite_link 仅在 is_branded_content=true 且达人已加入活动时生效，本页不传。
 */
public final class TkTiktokBusinessOrganicPublishRules {

    public static final int PHOTO_IMAGE_LIMIT = 35;

    private static final Set<String> PHOTO_PRIVACY_LEVELS = Collections.unmodifiableSet(
            new java.util.HashSet<>(Arrays.asList("PUBLIC_TO_EVERYONE", "MUTUAL_FOLLOW_FRIENDS",
                    "FOLLOWER_OF_CREATOR", "SELF_ONLY")));

    /** Official /business/photo/publish/ file types: JPG, JPEG, or WebP. PNG is rejected by TikTok. */
    public static final Set<String> OFFICIAL_PHOTO_IMAGE_EXTENSIONS = Collections.unmodifiableSet(
            new java.util.LinkedHashSet<>(Arrays.asList("jpg", "jpeg", "webp")));

    /** Page-allowed types for Business Organic local upload. Do not reuse as the default OSS allow-list. */
    public static final Set<String> BUSINESS_PUBLISH_CONTENT_TYPES = Collections.unmodifiableSet(
            new java.util.LinkedHashSet<>(Arrays.asList(
                    "video/mp4", "video/quicktime", "video/mov", "video/webm",
                    "image/jpeg", "image/png", "image/webp")));


    private TkTiktokBusinessOrganicPublishRules() {
    }

    public static String requireVerifiedMediaUrl(String url, String propertyDomain, String ossOrigin) {
        String rewritten = TkTiktokOneAttachRules.preferPropertyDomain(url, propertyDomain, ossOrigin);
        return TkTiktokOneAttachRules.requireVerifiedVideoUrl(rewritten, propertyDomain);
    }

    public static List<String> requireVerifiedMediaUrls(List<String> urls, String propertyDomain, String ossOrigin) {
        if (urls == null || urls.isEmpty()) {
            throw new IllegalArgumentException("图文发布需要至少 1 张已验证域名上的图片 URL");
        }
        if (urls.size() > PHOTO_IMAGE_LIMIT) {
            throw new IllegalArgumentException("图文发布最多 35 张图片");
        }
        assertOfficialPhotoImageFormats(urls);
        List<String> result = new ArrayList<>();
        for (String url : urls) {
            result.add(requireVerifiedMediaUrl(url, propertyDomain, ossOrigin));
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Official photo posts only accept JPG, JPEG, or WebP. Sending PNG yields
     * later async status FAILED / file_format_check_failed.
     */
    public static void assertOfficialPhotoImageFormats(List<String> photoImages) {
        if (photoImages == null || photoImages.isEmpty()) {
            return;
        }
        for (String url : photoImages) {
            String path = url == null ? "" : url.trim();
            int query = path.indexOf('?');
            if (query >= 0) {
                path = path.substring(0, query);
            }
            String extension = FileUtil.extName(path).toLowerCase(Locale.ROOT);
            if (!OFFICIAL_PHOTO_IMAGE_EXTENSIONS.contains(extension)) {
                String shown = StrUtil.isBlank(extension) ? "当前文件" : extension.toUpperCase(Locale.ROOT);
                throw new IllegalArgumentException(
                        "官方图文发布仅支持 JPG、JPEG 或 WebP 图片，不支持 " + shown + "。请改用这些格式后重试。");
            }
        }
    }

    /**
     * Derive a safe Content-Type from the file extension. The supplied multipart MIME is ignored
     * so a crafted Content-Type cannot widen the allow-list.
     */
    public static String normalizeBusinessMediaContentType(String fileName, String supplied) {
        String extension = FileUtil.extName(fileName == null ? "" : fileName).toLowerCase(Locale.ROOT);
        switch (extension) {
            case "mp4":
                return "video/mp4";
            case "mov":
                return "video/quicktime";
            case "webm":
                return "video/webm";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "png":
                return "image/png";
            case "webp":
                return "image/webp";
            default:
                throw new IllegalArgumentException("仅支持 mp4 / mov / webm 视频或 jpeg / png / webp 图片");
        }
    }

    public static String mergeCaption(String caption, List<String> hashtags) {
        StringBuilder text = new StringBuilder(StrUtil.blankToDefault(caption, "").trim());
        if (hashtags != null) {
            for (String raw : hashtags) {
                if (StrUtil.isBlank(raw)) {
                    continue;
                }
                String tag = raw.trim();
                if (tag.startsWith("#")) {
                    tag = tag.substring(1);
                }
                if (StrUtil.isBlank(tag)) {
                    continue;
                }
                String token = "#" + tag;
                if (text.toString().toLowerCase(Locale.ROOT).contains(token.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                if (text.length() > 0 && !Character.isWhitespace(text.charAt(text.length() - 1))) {
                    text.append(' ');
                }
                text.append(token);
            }
        }
        return text.toString();
    }

    static void validateCenterPostSettings(String mediaType, String privacyLevel, Boolean disableComment,
                                           Boolean disableDuet, Boolean disableStitch, Map<?, ?> settings) {
        if ("PHOTO".equals(mediaType)) {
            String level = StrUtil.trim(privacyLevel);
            if (StrUtil.isBlank(level)) {
                throw new IllegalArgumentException("请选择本次图文作品的可见范围");
            }
            Object raw = settings.get("privacy_level_options");
            List<?> options = raw instanceof List ? (List<?>) raw : raw instanceof String
                    ? Arrays.asList(((String) raw).split("[,;，；]")) : Collections.emptyList();
            if (!PHOTO_PRIVACY_LEVELS.contains(level) || options.stream().noneMatch(
                    option -> option instanceof String && level.equals(((String) option).trim()))) {
                throw new IllegalArgumentException("当前账号不支持所选可见范围，请刷新账号限制后重试");
            }
        }
        requireInteractionAllowed(disableComment, settings.get("comment_disabled"), "评论");
        if ("VIDEO".equals(mediaType)) {
            requireInteractionAllowed(disableDuet, settings.get("duet_disabled"), "合拍");
            requireInteractionAllowed(disableStitch, settings.get("stitch_disabled"), "拼接");
        }
    }

    private static void requireInteractionAllowed(Boolean disable, Object accountDisabled, String label) {
        if (Boolean.FALSE.equals(disable) && !Boolean.FALSE.equals(accountDisabled) && !"false".equals(accountDisabled)) {
            throw new IllegalArgumentException("当前账号不允许开启" + label + "，请刷新账号限制后重试");
        }
    }

    public static Map<String, Object> videoPublishBody(String openId, String videoUrl, String caption,
                                                       boolean uploadToDraft, String locationId, String locationName,
                                                       Boolean disableComment, Boolean disableDuet, Boolean disableStitch,
                                                       Boolean isAiGenerated, Integer thumbnailOffset,
                                                       String customThumbnailUrl) {
        if (StrUtil.hasBlank(openId, videoUrl)) {
            throw new IllegalArgumentException("商务发布需要 business_id 和已验证 video_url");
        }
        Map<String, Object> postInfo = new LinkedHashMap<>();
        putRequiredOrganicDisclosure(postInfo);
        if (StrUtil.isNotBlank(caption)) {
            postInfo.put("caption", caption);
        }
        if (uploadToDraft) {
            postInfo.put("upload_to_draft", Boolean.TRUE);
        }
        putIfHasText(postInfo, "location_id", locationId);
        putIfHasText(postInfo, "location_name", locationName);
        putIfNotNull(postInfo, "disable_comment", disableComment);
        putIfNotNull(postInfo, "disable_duet", disableDuet);
        putIfNotNull(postInfo, "disable_stitch", disableStitch);
        putIfNotNull(postInfo, "is_ai_generated", isAiGenerated);
        if (thumbnailOffset != null && StrUtil.isBlank(customThumbnailUrl)) {
            postInfo.put("thumbnail_offset", thumbnailOffset);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", openId);
        body.put("video_url", videoUrl);
        if (StrUtil.isNotBlank(customThumbnailUrl)) {
            body.put("custom_thumbnail_url", customThumbnailUrl);
        }
        body.put("post_info", postInfo);
        assertNoBrandedOrInviteFields(body);
        return Collections.unmodifiableMap(body);
    }

    public static Map<String, Object> photoPublishBody(String openId, List<String> photoImages, Integer coverIndex,
                                                       String title, String caption, boolean draft,
                                                       String locationId, String locationName, String privacyLevel,
                                                       Boolean disableComment, Boolean autoAddMusic) {
        if (StrUtil.isBlank(openId)) {
            throw new IllegalArgumentException("商务图文发布需要 business_id");
        }
        if (photoImages == null || photoImages.isEmpty()) {
            throw new IllegalArgumentException("商务图文发布需要 photo_images");
        }
        assertOfficialPhotoImageFormats(photoImages);
        Map<String, Object> postInfo = new LinkedHashMap<>();
        putRequiredOrganicDisclosure(postInfo);
        postInfo.put("privacy_level", StrUtil.blankToDefault(privacyLevel, "PUBLIC_TO_EVERYONE").trim());
        if (StrUtil.isNotBlank(title)) {
            postInfo.put("title", title.trim());
        }
        if (StrUtil.isNotBlank(caption)) {
            postInfo.put("caption", caption);
        }
        if (draft) {
            postInfo.put("is_draft", Boolean.TRUE);
        }
        putIfHasText(postInfo, "location_id", locationId);
        putIfHasText(postInfo, "location_name", locationName);
        putIfNotNull(postInfo, "disable_comment", disableComment);
        putIfNotNull(postInfo, "auto_add_music", autoAddMusic);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_id", openId);
        body.put("photo_images", photoImages);
        if (coverIndex != null) {
            body.put("photo_cover_index", coverIndex);
        }
        body.put("post_info", postInfo);
        assertNoBrandedOrInviteFields(body);
        return Collections.unmodifiableMap(body);
    }

    public static void assertNoBrandedOrInviteFields(Map<String, Object> body) {
        if (body == null) {
            throw new IllegalStateException("商务纯发布请求体不能为空");
        }
        rejectInviteLink(body, "请求根对象");
        rejectRootDisclosureFlags(body);
        Object postInfo = body.get("post_info");
        if (!(postInfo instanceof Map)) {
            throw new IllegalStateException("商务纯发布需要 post_info，且必须包含 is_brand_organic=false 与 is_branded_content=false");
        }
        Map<?, ?> info = (Map<?, ?>) postInfo;
        rejectInviteLink(info, "post_info");
        requireFalseDisclosure(info, "is_brand_organic");
        requireFalseDisclosure(info, "is_branded_content");
    }

    /** Official Required disclosure flags for a non-branded organic post. Never omit, never true. */
    private static void putRequiredOrganicDisclosure(Map<String, Object> postInfo) {
        postInfo.put("is_brand_organic", Boolean.FALSE);
        postInfo.put("is_branded_content", Boolean.FALSE);
    }

    private static void rejectInviteLink(Map<?, ?> map, String where) {
        if (map.containsKey("tto_invite_link")) {
            throw new IllegalStateException("商务纯发布不得在" + where + "中传 tto_invite_link"
                    + "（该字段用于品牌内容 / TTO 挂载，请使用「发布并挂载」）");
        }
    }

    private static void rejectRootDisclosureFlags(Map<?, ?> body) {
        for (String name : new String[] {"is_brand_organic", "is_branded_content"}) {
            if (body.containsKey(name)) {
                throw new IllegalStateException("商务纯发布不得在请求根对象中传 " + name + "，该字段只属于 post_info 且必须为 false");
            }
        }
    }

    private static void requireFalseDisclosure(Map<?, ?> map, String name) {
        if (!map.containsKey(name)) {
            throw new IllegalStateException("商务纯发布的 post_info 必须包含 " + name + "=false（官方 Required，省略会被拒绝）");
        }
        if (!Boolean.FALSE.equals(map.get(name))) {
            throw new IllegalStateException("商务纯发布的 post_info." + name + " 必须为 false，禁止传 true 或其它值");
        }
    }

    private static void putIfHasText(Map<String, Object> target, String key, String value) {
        if (StrUtil.isNotBlank(value)) {
            target.put(key, value.trim());
        }
    }

    private static void putIfNotNull(Map<String, Object> target, String key, Object value) {
        if (value != null) {
            target.put(key, value);
        }
    }
}
