package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TkTiktokBusinessOrganicPublishRulesTest {

    private static final String DOMAIN = "https://tkpublish.fnn.net.cn";
    private static final String OSS = "tk-video-create.oss-cn-beijing.aliyuncs.com";

    @Test
    void requireVerifiedMediaUrl_rewritesSameBucketOssAndRejectsOtherHosts() {
        String rewritten = TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(
                "https://tk-video-create.oss-cn-beijing.aliyuncs.com/tk/1/video.mp4", DOMAIN, OSS);
        assertEquals("https://tkpublish.fnn.net.cn/tk/1/video.mp4", rewritten);
        assertEquals("https://tkpublish.fnn.net.cn/tk/1/a.jpg",
                TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(
                        "https://tkpublish.fnn.net.cn/tk/1/a.jpg", DOMAIN, OSS));
        assertThrows(IllegalArgumentException.class, () ->
                TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(
                        "https://example.com/a.mp4", DOMAIN, OSS));
    }

    @Test
    void videoPublishBody_omitsBrandedFieldsAndSupportsDraft() {
        Map<String, Object> body = TkTiktokBusinessOrganicPublishRules.videoPublishBody(
                "open-1", "https://tkpublish.fnn.net.cn/a.mp4", "hello #cat",
                true, "loc-1", "Tokyo", Boolean.FALSE, null, null, Boolean.TRUE, 1000, null);
        assertEquals("open-1", body.get("business_id"));
        assertEquals("https://tkpublish.fnn.net.cn/a.mp4", body.get("video_url"));
        assertFalse(body.containsKey("tto_invite_link"));
        assertFalse(body.containsKey("is_branded_content"));
        @SuppressWarnings("unchecked")
        Map<String, Object> postInfo = (Map<String, Object>) body.get("post_info");
        assertEquals("hello #cat", postInfo.get("caption"));
        assertEquals(Boolean.TRUE, postInfo.get("upload_to_draft"));
        assertEquals("loc-1", postInfo.get("location_id"));
        assertEquals("Tokyo", postInfo.get("location_name"));
        assertEquals(Boolean.TRUE, postInfo.get("is_ai_generated"));
        assertFalse(postInfo.containsKey("tto_invite_link"));
        assertFalse(postInfo.containsKey("is_branded_content"));
        assertFalse(postInfo.containsKey("is_brand_organic"));
        assertFalse(postInfo.containsKey("privacy_level"));
    }

    @Test
    void photoPublishBody_omitsBrandedFieldsAndUsesCaptionAndDraft() {
        Map<String, Object> body = TkTiktokBusinessOrganicPublishRules.photoPublishBody(
                "open-1", Arrays.asList("https://tkpublish.fnn.net.cn/a.jpg"), 0,
                "title", "caption #tag", true, null, null, "PUBLIC_TO_EVERYONE", Boolean.FALSE, Boolean.TRUE);
        assertEquals(Arrays.asList("https://tkpublish.fnn.net.cn/a.jpg"), body.get("photo_images"));
        assertEquals(0, body.get("photo_cover_index"));
        @SuppressWarnings("unchecked")
        Map<String, Object> postInfo = (Map<String, Object>) body.get("post_info");
        assertEquals("PUBLIC_TO_EVERYONE", postInfo.get("privacy_level"));
        assertEquals("title", postInfo.get("title"));
        assertEquals("caption #tag", postInfo.get("caption"));
        assertEquals(Boolean.TRUE, postInfo.get("is_draft"));
        assertFalse(postInfo.containsKey("is_branded_content"));
        assertFalse(postInfo.containsKey("is_brand_organic"));
        assertFalse(postInfo.containsKey("tto_invite_link"));
    }

    @Test
    void mergeCaption_appendsMissingHashtags() {
        assertEquals("hello #cat #dog",
                TkTiktokBusinessOrganicPublishRules.mergeCaption("hello #cat", Arrays.asList("dog", "#cat", "")));
    }

    @Test
    void assertNoBrandedOrInviteFields_rejectsInviteLink() {
        Map<String, Object> body = new HashMap<>();
        body.put("business_id", "x");
        Map<String, Object> postInfo = new HashMap<>();
        postInfo.put("tto_invite_link", "https://www.tiktok.com/t/x");
        body.put("post_info", postInfo);
        assertThrows(IllegalStateException.class, () ->
                TkTiktokBusinessOrganicPublishRules.assertNoBrandedOrInviteFields(body));
        Map<String, Object> branded = new HashMap<>();
        branded.put("is_branded_content", false);
        assertThrows(IllegalStateException.class, () ->
                TkTiktokBusinessOrganicPublishRules.assertNoBrandedOrInviteFields(branded));
    }

    @Test
    void requireVerifiedMediaUrls_enforcesLimit() {
        List<String> tooMany = CollectionsN(36);
        assertThrows(IllegalArgumentException.class, () ->
                TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrls(tooMany, DOMAIN, OSS));
    }

    private static List<String> CollectionsN(int n) {
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(DOMAIN + "/p" + i + ".jpg");
        }
        return list;
    }
}
