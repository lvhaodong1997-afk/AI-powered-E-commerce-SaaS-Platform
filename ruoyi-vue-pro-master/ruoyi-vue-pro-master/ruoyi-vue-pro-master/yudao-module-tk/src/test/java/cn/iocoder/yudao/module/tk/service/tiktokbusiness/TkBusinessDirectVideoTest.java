package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiContext;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TkBusinessDirectVideoTest {
    private static final String URL = "https://tkpublish.fnn.net.cn/TK/AI_Generator_Fast/final-video/17/%E6%B5%8B%E8%AF%95.mp4";

    @Test
    void mapsOnlyTheConfiguredOssOriginAndDropsSigningParameters() {
        String origin = "tk-video-create.oss-cn-beijing.aliyuncs.com";
        String raw = URL.replace("tkpublish.fnn.net.cn", origin);
        assertEquals(URL, TkBusinessOpenService.mapOssVideoUrl(raw + "?Expires=123&Signature=secret",
                "tkpublish.fnn.net.cn", origin).toASCIIString());
        for (String invalid : new String[] {URL, raw + "#fragment", raw.replace(origin, origin + ".invalid"),
                raw.replace(origin, "user@" + origin), raw.replace("/TK/", "/TK/%2e%2e/")}) {
            assertThrows(TkOpenApiException.class,
                    () -> TkBusinessOpenService.mapOssVideoUrl(invalid, "tkpublish.fnn.net.cn", origin));
        }
    }

    @Test
    void acceptsOnlyBoundedHttpsVideoObjectsWithoutQueriesOrAmbiguousPaths() {
        assertEquals(URL, TkBusinessOpenService.directVideoUrl(URL, 1_000_000_000L).toASCIIString());
        for (String invalid : new String[] {URL + "?signature=abc", URL + "#part",
                URL.replace("https:", "http:"), URL.replace(".net.cn/", ".net.cn.evil.test/"),
                URL.replace("/TK/", "/TK/%2e%2e/"), URL.replace("/TK/", "/private/"),
                URL.replace(".net.cn/", ".net.cn:443/"), URL.replace(".mp4", ".jpg")}) {
            assertThrows(TkOpenApiException.class, () -> TkBusinessOpenService.directVideoUrl(invalid, 200));
        }
        assertThrows(TkOpenApiException.class, () -> TkBusinessOpenService.directVideoUrl(URL, 1_000_000_001L));
        assertThrows(TkOpenApiException.class, () -> TkBusinessOpenService.directVideoUrl(URL, 0));
    }

    @Test
    void deniesAnUnlistedClientBeforeReadingConnections() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TkBusinessOpenService service = new TkBusinessOpenService(jdbc, null, null);
        TkOpenApiContext.set(new TkOpenApiPrincipal("unlisted", "test", "tiktok-business.publish"), "test", true);
        try {
            assertThrows(TkOpenApiException.class, () -> service.registerVideoUrl(null, "unused", new TkBusinessOpenService.VideoUrl()));
            verifyNoInteractions(jdbc);
        } finally {
            TkOpenApiContext.clear();
        }
    }
}
