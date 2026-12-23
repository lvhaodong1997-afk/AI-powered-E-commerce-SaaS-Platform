package cn.iocoder.yudao.module.tk.service.generation.pipeline;

import cn.iocoder.yudao.module.tk.controller.admin.generation.vo.TkGenerationTaskCreateReqVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkGenerationTaskDO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TkSubtitleStudioTest {
    @TempDir Path dir;

    @Test void decimalsKeepOneAnchorAndCannotMatchAnInteger() {
        DefaultTkSubtitleTimelineService service = new DefaultTkSubtitleTimelineService();
        List<String> units = ReflectionTestUtils.invokeMethod(service, "buildSubtitleUnits", "Only $19.99 today");
        assertEquals(List.of("Only", "$19.99", "today"), units);
        TkSubtitleTimeline source = new TkSubtitleTimeline();
        source.setAudioDuration(3);
        source.setSegments(List.of(new TkSubtitleSegment("Only $19.99 today", 0, 3, null, 0, 0, List.of(
                new TkSubtitleWord("Only", 0, .5, false), new TkSubtitleWord("$19.99", .5, 2, false),
                new TkSubtitleWord("today", 2, 3, false)))));
        for (String amount : List.of("$19.99", "$1999")) {
            TkSubtitleTimeline timeline = ReflectionTestUtils.invokeMethod(service, "rebuildExactTimelineWithScriptText",
                    TkGenerationTaskDO.builder().build(), "Only " + amount + " today", source, List.of(amount));
            TkSubtitleSegment caption = timeline.getSegments().get(0);
            assertEquals(amount.equals("$19.99"), caption.getWordTimingReliable());
            assertEquals("Only " + amount + " today", caption.getText());
        }
    }

    @Test void keepOffersAndModelsTogether() {
        DefaultTkSubtitleTimelineService service = new DefaultTkSubtitleTimelineService();
        TkGenerationTaskDO task = TkGenerationTaskDO.builder().subtitleStyle("tiktok_large").build();
        for (String atom : List.of("$19.99", "50% OFF", "iPhone 17 Pro Max", "500 ml", "SPF50+", "买一送一", "$1,299.90")) {
            for (String text : List.of("今天下单就能买到" + atom + "非常划算哦", "I really like this " + atom + " for today")) {
                List<String> parts = ReflectionTestUtils.invokeMethod(service, "splitSentences", task, text);
                assertTrue(parts.stream().anyMatch(s -> s.contains(atom)), parts.toString());
                assertEquals(text.replace(" ", ""), String.join("", parts).replace(" ", ""));
                for (int i = 1; i < atom.length(); i++) assertFalse(TkSubtitleTextSegmentationSupport
                        .safeLineBoundaries(text).test(text.indexOf(atom) + i), atom);
            }
        }
    }

    @Test void repeatPhrasesAndAvoidPartialMatches() {
        List<TkSubtitleWord> words = new ArrayList<>();
        for (String word : List.of("free", "shipping,", "FREE", "shipping", "coffee", "renew"))
            words.add(new TkSubtitleWord(word, 0, 1, false));
        DefaultTkSubtitleTimelineService.markKeywordPhrases(words, List.of("free shipping", "off", "new"));
        for (int i = 0; i < words.size(); i++) assertEquals(i < 4, words.get(i).isKeyword());
        List<String> keys = new DefaultTkKeywordHighlightService().resolveKeywords(TkGenerationTaskDO.builder()
                .subtitleKeywordEnabled(true).subtitleStyle("price_flash").build(), "renew coffee 500ml iPhone 17 Pro now $19.99");
        assertEquals(List.of("$19.99"), keys);
    }

    @Test void preserveSilenceWithoutInventingWordTimes() {
        TkSubtitleSegment s = new TkSubtitleSegment("Hello world", 0, 2, null, 0, 0, List.of(
                new TkSubtitleWord("Hello", 0, .7, false), new TkSubtitleWord("world", 1.3, 2, false)));
        List<TkSubtitleSegment> split = DefaultTkSubtitleTimelineService.splitAtPauses(List.of(s));
        assertEquals(2, split.size());
        assertEquals(.7, split.get(0).getEnd());
        assertEquals(1.3, split.get(1).getStart());
        s.setWordTimingReliable(false);
        assertEquals(List.of(s), DefaultTkSubtitleTimelineService.splitAtPauses(List.of(s)));
    }

    @Test void resolveAndFreezeTemplateForEachTask() {
        TkGenerationTaskCreateReqVO request = new TkGenerationTaskCreateReqVO();
        request.setSubtitleMode("random");
        request.setSubtitlePool(List.of("bad"));
        assertThrows(IllegalArgumentException.class, () -> TkSubtitleTemplates.shufflePool(request));
        request.setSubtitlePool(List.of("chalk", "classic_white", "chalk", "bad"));
        assertEquals(Set.of("chalk", "classic_white"), new HashSet<>(TkSubtitleTemplates.shufflePool(request)));
        request.setSubtitleMode("smart");
        assertEquals("price_flash", TkSubtitleTemplates.choose(request, "只要19.99元"));
        assertEquals("step_card", TkSubtitleTemplates.choose(request, "Step 1: Unbox"));
        assertEquals("classic_white", TkSubtitleTemplates.choose(request, "iPhone 17 Pro"));
        String config = TkSubtitleTemplates.withMotion("{\"scriptMode\":\"MANUAL\"}", "pop");
        assertTrue(config.contains("MANUAL"));
        assertEquals("pop", TkSubtitleTemplates.motion(TkGenerationTaskDO.builder().generationRouteConfig(config).build()));
    }

    @Test void renderCatalogAndAllMotions() throws Exception {
        assertEquals(30, TkSubtitleTemplates.STYLES.size());
        Set<String> motions = new HashSet<>();
        DefaultTkAssSubtitleRenderService renderer = new DefaultTkAssSubtitleRenderService();
        Path output = Path.of(System.getProperty("tk.subtitle.samples", dir.toString()));
        Files.createDirectories(output);
        for (String id : TkSubtitleTemplates.STYLES.keySet()) {
            String effect = TkSubtitleTemplates.motion("template", id);
            motions.add(effect);
            TkGenerationTaskDO task = TkGenerationTaskDO.builder().subtitleStyle(id).subtitleKeywordEnabled(true)
                    .subtitleKaraokeEnabled(TkSubtitleTemplates.timed(effect)).scriptText("Today only $19.99")
                    .generationRouteConfig(TkSubtitleTemplates.withMotion(null, effect)).build();
            TkSubtitleSegment segment = new TkSubtitleSegment(task.getScriptText(), 0, 3, "bottom_center", 540, 1450,
                    List.of(new TkSubtitleWord("Today", .05, .7, false), new TkSubtitleWord("only", .8, 1.5, true),
                            new TkSubtitleWord("$19.99", 1.6, 2.9, true)));
            TkSubtitleLayout layout = new TkSubtitleLayout(List.of(segment));
            Path file = output.resolve(id + ".ass");
            renderer.render(task, layout, file.toFile());
            String ass = Files.readString(file);
            assertTrue(ass.contains("Dialogue:"));
            assertTrue(ass.contains("$19.99"));
            assertEquals("sweep".equals(effect), ass.contains("\\kf"));
            assertEquals("fade".equals(effect), ass.contains("\\fad("));
            assertEquals(Set.of("type", "pop", "reveal", "bounce").contains(effect), ass.contains("\\t("), id);
            if ("price".equals(effect)) assertTrue(ass.contains("\\fscx118"));
            if ("marker".equals(effect)) assertTrue(ass.contains("\\bord6"));
            segment.setWordTimingReliable(false);
            String fallback = Files.readString(renderer.render(task, layout, dir.resolve("plain.ass").toFile()).toPath());
            if (TkSubtitleTemplates.timed(effect)) assertFalse(fallback.contains("\\kf") || fallback.contains("\\t("));
            TkSubtitleTimeline timeline = new TkSubtitleTimeline();
            timeline.setSegments(List.of(segment));
            Map<String, Integer> checks = TkSubtitleChecks.inspect(task, layout, TkSubtitleKaraokeQuality.inspect(task, timeline));
            assertEquals(1, checks.get("scriptMatch"));
            assertEquals(0, checks.get("timingCoverage"));
            assertFalse(checks.containsKey("obstructions"));
        }
        assertEquals(9, motions.size());
    }
}
