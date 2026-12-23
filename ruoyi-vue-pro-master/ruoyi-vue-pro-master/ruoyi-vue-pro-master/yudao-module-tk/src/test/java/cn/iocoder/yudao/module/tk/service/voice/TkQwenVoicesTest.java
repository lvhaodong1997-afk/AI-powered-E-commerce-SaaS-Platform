package cn.iocoder.yudao.module.tk.service.voice;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import org.junit.jupiter.api.Test;
import java.util.Collections;
import java.util.List;
import cn.iocoder.yudao.module.tk.controller.admin.voice.vo.TkMiniMaxVoiceOptionRespVO;
import static org.junit.jupiter.api.Assertions.*;

class TkQwenVoicesTest {
    @Test void validatesVoiceAndLanguageWithoutVendorCalls() {
        assertEquals("qwen_Cherry", TkQwenVoices.resolve(null, null, null, "pt-BR"));
        assertEquals("qwen_Eldric Sage", TkQwenVoices.resolve("QWEN", null, "qwen_Eldric Sage", "en_GB"));
        assertThrows(ServiceException.class, () -> TkQwenVoices.resolve("QWEN", null, "old", "zh"));
        assertThrows(ServiceException.class, () -> TkQwenVoices.resolve("QWEN", 9L, null, "zh"));
        for (String locale : new String[]{"vi-vn", "th-th", "tr-tr", "nl-nl"}) {
            assertThrows(ServiceException.class, () -> TkQwenVoices.language(locale));
        }
    }

    @Test void catalogRetainsPreviewsAndScopedFavorites() {
        List<TkMiniMaxVoiceOptionRespVO> options = TkQwenVoices.options("zh-cn", Collections.singleton("qwen_Ethan"));
        assertEquals(48, options.size());
        assertEquals(48, options.stream().map(v -> v.getVoiceId()).distinct().count());
        assertTrue(options.stream().allMatch(v -> v.getPreviewUrl().startsWith("https://help-static-aliyun-doc.")));
        assertEquals(1, options.stream().filter(v -> v.getIsDefault()).count());
        assertEquals("qwen_Ethan", options.stream().filter(v -> v.getFavorite()).findFirst().get().getVoiceId());
        assertFalse(TkQwenVoices.options("en", Collections.emptyList()).stream().anyMatch(v -> v.getFavorite()));
    }
}
