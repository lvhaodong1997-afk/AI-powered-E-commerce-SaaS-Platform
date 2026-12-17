package cn.iocoder.yudao.module.tk.service.channel;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TkOpenYouTubeInsightsTest {
    @Test
    void privateUploadTimeIsNotAPublicationTimeAndZeroIsNotMissing() throws Exception {
        ObjectNode video = TkChannelHttp.JSON.createObjectNode().put("id", "abcdefghijk");
        video.putObject("snippet").put("channelId", "owned").put("publishedAt", "2026-12-17T03:10:00Z");
        video.putObject("status").put("privacyStatus", "private").put("publishAt", "2026-12-18T03:10:00Z");
        video.putObject("statistics").put("viewCount", "0").put("likeCount", "2");
        Map<String, Object> result = TkOpenYouTubeInsightsService.snapshot(video, "owned");
        assertNull(result.get("publishedAt"));
        assertEquals("2026-12-18T03:10:00Z", result.get("scheduledAt"));
        assertEquals(0L, result.get("viewCount"));
        assertEquals(2L, result.get("likeCount"));
        assertNull(result.get("commentCount"));
        assertEquals("UNAVAILABLE", TkOpenYouTubeInsightsService.snapshot(video, "another").get("state"));
    }
}
