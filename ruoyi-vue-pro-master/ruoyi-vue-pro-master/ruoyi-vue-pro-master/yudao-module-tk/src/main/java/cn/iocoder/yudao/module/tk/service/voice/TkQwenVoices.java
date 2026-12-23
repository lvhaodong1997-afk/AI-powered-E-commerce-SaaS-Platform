package cn.iocoder.yudao.module.tk.service.voice;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.controller.admin.voice.vo.TkMiniMaxVoiceOptionRespVO;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

public final class TkQwenVoices {
    public static final String DEFAULT = "qwen_Cherry";
    private static final String PREVIEW = "https://help-static-aliyun-doc.aliyuncs.com/file-manage-files/zh-CN/";
    private static final Map<String, JsonNode> CATALOG = load();

    private TkQwenVoices() {}

    private static Map<String, JsonNode> load() {
        Map<String, JsonNode> entries = new LinkedHashMap<>();
        try (InputStream in = TkQwenVoices.class.getResourceAsStream("/voice/qwen_voice_catalog.json")) {
            for (JsonNode entry : JsonUtils.getObjectMapper().readTree(in)) {
                String code = "qwen_" + entry.get("id").asText();
                if (entries.put(code, entry) != null) throw new IllegalStateException("Duplicate Qwen voice");
            }
        } catch (IOException e) {
            throw new IllegalStateException("Missing Qwen voice catalog", e);
        }
        if (!entries.containsKey(DEFAULT)) throw new IllegalStateException("Missing Qwen default");
        return Collections.unmodifiableMap(entries);
    }

    public static String language(String locale) {
        String code = StrUtil.blankToDefault(locale, "zh").trim().toLowerCase(Locale.ROOT).split("[-_]", 2)[0];
        if (!StrUtil.equalsAny(code, "zh", "en", "de", "it", "pt", "es", "ja", "ko", "fr", "ru")) {
            throw new ServiceException(400, "千问暂不支持该语言，请选择其他配音渠道");
        }
        return code;
    }

    public static String resolve(String provider, Long profileId, String voiceCode, String locale) {
        language(locale);
        // Only a legacy request may carry a vendor ID that has no Qwen equivalent.
        if ("MINIMAX".equalsIgnoreCase(StrUtil.trim(provider))) voiceCode = DEFAULT;
        String code = StrUtil.blankToDefault(StrUtil.trim(voiceCode), DEFAULT);
        if (profileId != null || !CATALOG.containsKey(code)) {
            throw new ServiceException(400, "千问音色无效，请重新选择");
        }
        return code;
    }

    public static List<TkMiniMaxVoiceOptionRespVO> options(String locale, Collection<String> favorites) {
        String language = language(locale);
        List<TkMiniMaxVoiceOptionRespVO> result = new ArrayList<>();
        CATALOG.forEach((code, entry) -> result.add(new TkMiniMaxVoiceOptionRespVO()
                .setVoiceId(code).setValue(code).setLabel(entry.get("id").asText())
                .setModel("qwen3-tts-flash").setLanguage(language).setGender(entry.get("gender").asText())
                .setDescription("zh".equals(language) ? entry.path("accent").asText() : null)
                .setPreviewUrl(PREVIEW + entry.get("preview").asText())
                .setFavorite(favorites.contains(code)).setIsDefault(DEFAULT.equals(code))));
        return result;
    }
}
