package cn.iocoder.yudao.module.tk.service.tiktokone;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TkTiktokOneAttachRulesTest {

    @Test
    void requireVerifiedVideoUrl_acceptsPropertyDomainOnly() {
        String url = TkTiktokOneAttachRules.requireVerifiedVideoUrl(
                "https://tkpublish.fnn.net.cn/tk/1/video.mp4",
                "https://tkpublish.fnn.net.cn");
        assertEquals("https://tkpublish.fnn.net.cn/tk/1/video.mp4", url);
        assertThrows(IllegalArgumentException.class, () ->
                TkTiktokOneAttachRules.requireVerifiedVideoUrl(
                        "https://tk-video-create.oss-cn-beijing.aliyuncs.com/tk/1/video.mp4",
                        "https://tkpublish.fnn.net.cn"));
        assertThrows(IllegalArgumentException.class, () ->
                TkTiktokOneAttachRules.requireVerifiedVideoUrl(
                        "https://www.tiktok.com/@user/video/1",
                        "https://tkpublish.fnn.net.cn"));
        assertThrows(IllegalArgumentException.class, () ->
                TkTiktokOneAttachRules.requireVerifiedVideoUrl("https://tkpublish.fnn.net.cn/",
                        "https://tkpublish.fnn.net.cn"));
    }

    @Test
    void attachPublishBody_setsBrandedInviteAndOmitsDraftFlags() {
        Map<String, Object> body = TkTiktokOneAttachRules.attachPublishBody(
                "open-1", "https://tkpublish.fnn.net.cn/a.mp4",
                "https://www.tiktok.com/t/official/", "caption", null);
        assertEquals("open-1", body.get("business_id"));
        assertEquals("https://tkpublish.fnn.net.cn/a.mp4", body.get("video_url"));
        assertFalse(body.containsKey("upload_to_draft"));
        assertFalse(body.containsKey("is_draft"));
        @SuppressWarnings("unchecked")
        Map<String, Object> postInfo = (Map<String, Object>) body.get("post_info");
        assertEquals(Boolean.FALSE, postInfo.get("is_brand_organic"));
        assertEquals(Boolean.TRUE, postInfo.get("is_branded_content"));
        assertEquals("https://www.tiktok.com/t/official/", postInfo.get("tto_invite_link"));
        assertEquals("PUBLIC_TO_EVERYONE", postInfo.get("privacy_level"));
        assertEquals("caption", postInfo.get("caption"));
        assertFalse(postInfo.containsKey("upload_to_draft"));
        assertFalse(postInfo.containsKey("is_draft"));
    }

    @Test
    void assertNoDraftFlag_rejectsDrafts() {
        Map<String, Object> body = new HashMap<>(TkTiktokOneAttachRules.attachPublishBody(
                "open-1", "https://tkpublish.fnn.net.cn/a.mp4", "https://www.tiktok.com/t/x/", null, null));
        body.put("upload_to_draft", true);
        assertThrows(IllegalStateException.class, () -> TkTiktokOneAttachRules.assertNoDraftFlag(body));
    }

    @Test
    void joinBody_usesCreatorIdAndOfficialInviteLink() {
        Map<String, Object> body = TkTiktokOneAttachRules.joinBody("open-9", "https://www.tiktok.com/t/official/");
        assertEquals("open-9", body.get("creator_id"));
        assertEquals("https://www.tiktok.com/t/official/", body.get("tto_invite_link"));
        assertEquals(2, body.size());
    }

    @Test
    void alreadyJoinedAndPublishScopeHeuristics() {
        assertTrue(TkTiktokOneAttachRules.looksAlreadyJoined("400", "Creator already joined this campaign"));
        assertFalse(TkTiktokOneAttachRules.looksAlreadyJoined("40001", "invalid token"));
        assertTrue(TkTiktokOneAttachRules.hasPublishScope("user.info.basic,video.publish,video.upload"));
        assertFalse(TkTiktokOneAttachRules.hasPublishScope("video.upload,user.info.basic"));
    }

    @Test
    void preferPropertyDomain_rewritesKnownOssOriginOnly() {
        String rewritten = TkTiktokOneAttachRules.preferPropertyDomain(
                "https://tk-video-create.oss-cn-beijing.aliyuncs.com/tk/1/video.mp4",
                "https://tkpublish.fnn.net.cn",
                "tk-video-create.oss-cn-beijing.aliyuncs.com");
        assertEquals("https://tkpublish.fnn.net.cn/tk/1/video.mp4", rewritten);
        assertEquals("https://www.tiktok.com/@u/video/1",
                TkTiktokOneAttachRules.preferPropertyDomain("https://www.tiktok.com/@u/video/1",
                        "https://tkpublish.fnn.net.cn", "tk-video-create.oss-cn-beijing.aliyuncs.com"));
    }

    @Test
    void registeredCallbacks_matchExactPortalValues() {
        assertEquals("https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-business-auth/callback/",
                TkTiktokOneAttachRules.REGISTERED_BUSINESS_CALLBACK);
        assertTrue(TkTiktokOneAttachRules.REGISTERED_BUSINESS_CALLBACK.endsWith("/"));
        assertEquals("https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-tto-tcm-auth/callback",
                TkTiktokOneAttachRules.REGISTERED_TCM_CALLBACK);
        assertFalse(TkTiktokOneAttachRules.REGISTERED_TCM_CALLBACK.endsWith("/callback/"));
    }
}
