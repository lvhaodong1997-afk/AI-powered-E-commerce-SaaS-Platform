package cn.iocoder.yudao.module.tk.service.generation.pipeline;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.controller.admin.generation.vo.TkGenerationTaskCreateReqVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkGenerationTaskDO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Pattern;

public final class TkSubtitleTemplates {
    static final Map<String, JsonNode> STYLES = load();
    private static final Set<String> EFFECTS = Set.of("sweep", "pop", "reveal", "fade", "bounce", "marker", "price", "type", "still");
    private static final Set<String> TIMED = Set.of("sweep", "pop", "reveal", "type");
    private static final Pattern STEPS = Pattern.compile("步骤|第一步|首先|教程|\\b(step|how to|tutorial)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEAL = Pattern.compile("限时|折扣|买一送一|到手价|\\b(sale|discount|deal)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOOK = Pattern.compile("别再|终于|秘密|\\b(stop|secret|finally|pov)\\b", Pattern.CASE_INSENSITIVE);

    private TkSubtitleTemplates() { }

    private static Map<String, JsonNode> load() {
        Map<String, JsonNode> styles = new LinkedHashMap<>();
        try (InputStream stream = TkSubtitleTemplates.class.getResourceAsStream("/subtitle/templates.json")) {
            if (stream == null) throw new IllegalStateException("Subtitle template resource is missing");
            for (JsonNode entry : new ObjectMapper().readTree(stream)) styles.put(entry.path("id").asText(), entry);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load subtitle templates", e);
        }
        return Collections.unmodifiableMap(styles);
    }

    static JsonNode style(String id) {
        return STYLES.getOrDefault(id, STYLES.get("classic_white"));
    }

    static String recommend(String script) {
        if (TkSubtitleTextSegmentationSupport.OFFER.matcher(script).find()) return "price_flash";
        if (STEPS.matcher(script).find()) return "step_card";
        if (DEAL.matcher(script).find()) return "promo_bold";
        if (HOOK.matcher(script).find()) return "tiktok_large";
        if (StrUtil.containsAnyIgnoreCase(script, "品牌", "质感", "premium", "luxury")) return "brand_minimal";
        if (StrUtil.containsAnyIgnoreCase(script, "测评", "透气", "耐用", "review", "waterproof", "breathable")) return "clean_product";
        return "classic_white";
    }

    public static List<String> shufflePool(TkGenerationTaskCreateReqVO request) {
        if (!"random".equals(request.getSubtitleMode())) return List.of();
        List<String> pool = new ArrayList<>();
        if (request.getSubtitlePool() != null) {
            for (String id : request.getSubtitlePool()) {
                if (STYLES.containsKey(id) && !pool.contains(id)) pool.add(id);
            }
        }
        if (pool.isEmpty()) throw new IllegalArgumentException("请选择至少一个有效字幕模板");
        Collections.shuffle(pool);
        return pool;
    }

    public static String choose(TkGenerationTaskCreateReqVO request, String script) {
        if ("smart".equals(request.getSubtitleMode())) return recommend(StrUtil.nullToEmpty(script));
        if ("random".equals(request.getSubtitleMode())) return shufflePool(request).get(0);
        return style(request.getSubtitleStyle()).path("id").asText();
    }

    public static String motion(String requested, String style) {
        if ("template".equals(requested)) return style(style).path("effect").asText();
        return requested != null && EFFECTS.contains(requested) ? requested : null;
    }

    public static boolean timed(String effect) {
        return effect != null && TIMED.contains(effect);
    }

    public static String withMotion(String route, String effect) {
        if (effect == null) return route;
        ObjectNode snapshot = (ObjectNode) JsonUtils.parseTree(StrUtil.blankToDefault(route, "{}"));
        snapshot.put("subtitleEffect", effect);
        return JsonUtils.toJsonString(snapshot);
    }

    static String motion(TkGenerationTaskDO task) {
        String route = task.getGenerationRouteConfig();
        if (StrUtil.isNotBlank(route) && route.contains("subtitleEffect")) {
            String effect = motion(JsonUtils.parseTree(route).path("subtitleEffect").asText(), task.getSubtitleStyle());
            if (effect != null) return effect;
        }
        return Boolean.TRUE.equals(task.getSubtitleKaraokeEnabled()) ? "sweep" : "still";
    }
}
