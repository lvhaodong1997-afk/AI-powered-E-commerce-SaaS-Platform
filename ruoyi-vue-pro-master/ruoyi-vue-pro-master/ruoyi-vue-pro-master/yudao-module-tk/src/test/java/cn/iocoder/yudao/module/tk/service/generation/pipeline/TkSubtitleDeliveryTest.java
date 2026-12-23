package cn.iocoder.yudao.module.tk.service.generation.pipeline;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkGenerationTaskDO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TkSubtitleDeliveryTest {
    @TempDir Path dir;
    final DefaultTkAssSubtitleRenderService renderer = new DefaultTkAssSubtitleRenderService();
    String render(String size, String style, boolean karaoke, TkSubtitleSegment segment) throws Exception {
        Path ass = dir.resolve(size + "-" + style + "-" + karaoke + ".ass");
        renderer.render(TkGenerationTaskDO.builder().subtitleFontSize(size).subtitleStyle(style)
                .subtitleKaraokeEnabled(karaoke).subtitleActiveColor("#35F27A").subtitleKeywordColor("#FFD84D")
                .subtitleKeywordEnabled(true).build(), new TkSubtitleLayout(List.of(segment)), ass.toFile());
        return Files.readString(ass);
    }
    TkSubtitleSegment caption() {
        return new TkSubtitleSegment("Hello useful world", 2, 5, "bottom_center", 540, 1450,
                List.of(new TkSubtitleWord("Hello", 2.3, 2.8, false),
                        new TkSubtitleWord("useful", 3.4, 3.8, true), new TkSubtitleWord("world", 4.4, 4.9, false)));
    }
    String[] style(String ass) {
        return ass.lines().filter(s -> s.startsWith("Style:")).findFirst().orElseThrow().split(",");
    }
    @BeforeEach
    void useProductionFontsWhenSupplied() {
        String fonts = System.getProperty("tk.subtitle.fonts");
        if (fonts != null) {
            cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties properties =
                    new cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties();
            properties.getSubtitle().setFontsDir(fonts);
            ReflectionTestUtils.setField(renderer, "generationProperties", properties);
        }
    }

    @Test void fourFinalSizesReachActualAssAcrossEveryPreset() throws Exception {
        String[] sizes = {"small", "medium", "large", "extra_large"};
        int[] expected = {58, 68, 86, 96};
        for (int i = 0; i < sizes.length; i++) {
            for (String preset : List.of("classic_white", "yellow_keyword", "tiktok_large", "promo_bold",
                    "clean_product", "neon_pop", "yellow_story", "price_flash", "step_card", "brand_minimal", "comment_bubble")) {
                assertEquals(expected[i], Integer.parseInt(style(render(sizes[i], preset, false, caption()))[2]),
                        sizes[i] + " / " + preset);
            }
        }
    }
    @Test void screenshotCaptionFitsSmallMediumAndLargePresetsAndKeepsTimedWordGroups() throws Exception {
        for (String size : List.of("small", "medium", "large", "extra_large")) {
            for (String preset : List.of("classic_white", "yellow_keyword", "tiktok_large", "promo_bold",
                    "clean_product", "neon_pop", "yellow_story", "price_flash", "step_card", "brand_minimal", "comment_bubble")) {
                TkSubtitleSegment screenshot = sample("试试这个厚切芒果干。", List.of("试试", "这个", "厚切", "芒果干", "。"), 0, 5);
                String plain = render(size, preset, false, screenshot);
                String karaoke = render(size, preset, true, screenshot);
                assertFalse(plain.contains("\\N"), size + " / " + preset + ": " + plain);
                assertFalse(karaoke.contains("\\N"), size + " / " + preset + ": " + karaoke);
                assertFalse(plain.contains("\\fscx"), "Fitting captions retain the selected size");
                assertEquals(5, karaoke.split("\\Q{\\kf45}\\E", -1).length - 1);
                assertTrue(karaoke.contains("{\\k40}{\\kf45}"));
                assertTrue(karaoke.contains("{\\k25}{\\kf45}"));
            }
        }
    }

    @Test void legacyEnglishFallbackRetainsKeywordMetadataAndItsOriginalTimeSpan() throws Exception {
        String text = "Wonderful products improve everyday comfort with breathable material and lasting support";
        TkSubtitleSegment c = sample(text,
                List.of("Wonderful", "products", "improve", "everyday", "comfort", "with", "breathable", "material", "and", "lasting", "support"), 0, 10);
        c.setWordTimingReliable(false);
        String ass = render("extra_large", "classic_white", true, c);
        assertFalse(ass.contains("\\kf"));
        assertTrue(ass.contains("{\\c&H004DD8FF}improve{\\c&H00FFFFFF}"), ass);
        List<String> dialogues = ass.lines().filter(line -> line.startsWith("Dialogue:")).toList();
        assertTrue(dialogues.size() > 1);
        assertTrue(dialogues.get(0).contains("0:00:00.00"));
        assertTrue(dialogues.get(dialogues.size() - 1).contains("0:00:10.00"));
        assertEquals(text.replace(" ", ""), String.join("", dialogues.stream().map(line -> line.split(",", 10)[9]
                .replaceAll("\\{[^}]*}", "").replace("\\N", "").replace(" ", "")).toList()));
    }

    @Test void smallTwentyCjkCaptionFitsOneAssLineWithTheProductionFont() throws Exception {
        assumeTrue(System.getProperty("tk.subtitle.fonts") != null,
                "Supply -Dtk.subtitle.fonts with the production TTC fixtures");
        String text = "甲乙丙丁戊己庚辛壬癸甲乙丙丁戊己庚辛壬癸";
        TkSubtitleSegment c = new TkSubtitleSegment(text, 0, 3, "bottom_center", 540, 1450, List.of());
        String ass = render("small", "classic_white", false, c);
        assertFalse(ass.contains("\\N"), ass);
        assertFalse(ass.contains("\\fscx"), ass);
    }

    @Test void measuredEnglishWidthKeepsThinLongWordsOnOneLine() throws Exception {
        assumeTrue(System.getProperty("tk.subtitle.fonts") != null,
                "Supply -Dtk.subtitle.fonts with the production TTC fixtures");
        String text = "iiiiiiiiii iiiiiiiiii iiiiiiiiii iiiiiiiiii";
        TkSubtitleSegment c = new TkSubtitleSegment(text, 0, 3, "bottom_center", 540, 1450, List.of());
        String ass = render("small", "classic_white", false, c);
        assertEquals(1, ass.lines().filter(line -> line.startsWith("Dialogue:")).count());
        assertFalse(ass.contains("\\N"), ass);
        assertTrue(ass.contains("0:00:00.00,0:00:03.00"));
    }

    @Test void oversizedTimedWordStaysWholeAndPlainKaraokeShareTheScaledLayout() throws Exception {
        String first = "甲乙丙丁戊己庚辛壬癸甲乙丙丁";
        String second = "戊己庚辛壬癸甲乙";
        TkSubtitleSegment c = new TkSubtitleSegment(first + second, 0, 3, "bottom_center", 540, 1450,
                List.of(new TkSubtitleWord(first, .2, 1.7, true), new TkSubtitleWord(second, 2, 2.8, false)));
        String plain = render("extra_large", "classic_white", false, c);
        String karaoke = render("extra_large", "classic_white", true, c);
        String plainVisible = plain.lines().filter(line -> line.startsWith("Dialogue:")).findFirst().orElseThrow()
                .split(",", 10)[9].replaceAll("\\{[^}]*}", "");
        String karaokeVisible = karaoke.lines().filter(line -> line.startsWith("Dialogue:")).findFirst().orElseThrow()
                .split(",", 10)[9].replaceAll("\\{[^}]*}", "");
        assertEquals(first + "\\N" + second, plainVisible);
        assertEquals(plainVisible, karaokeVisible);
        assertTrue(plain.contains("\\fscx"));
        assertTrue(karaoke.contains("{\\k20}{\\kf150}"));
        assertTrue(karaoke.contains("{\\k30}{\\kf80}"));
        assertEquals(2, karaoke.split("\\Q{\\kf\\E", -1).length - 1);
        assertEquals(first, c.getWords().get(0).getText());
        assertEquals(.2, c.getWords().get(0).getStart());
        assertEquals(1.7, c.getWords().get(0).getEnd());
    }

    @Test void trimmedPunctuationUsesEarlierOriginalWordBoundaryForPlainAndKaraoke() {
        String first = "甲乙丙丁戊己庚辛壬癸甲";
        String text = first + "乙 。丙丁戊己庚辛";
        List<TkSubtitleWord> words = List.of(new TkSubtitleWord(first, .2, 1.1, false),
                new TkSubtitleWord("乙", 1.4, 1.8, false),
                new TkSubtitleWord("。丙丁戊己庚辛", 2, 2.8, false));
        TkSubtitleSegment segment = new TkSubtitleSegment(text, 0, 3, "bottom_center", 540, 1450, words);
        assertTrue(DefaultTkAssSubtitleRenderService.canRenderKaraoke(segment));
        TkSubtitleLineBreakSupport metrics = new TkSubtitleLineBreakSupport(dir.toString(),
                "Unavailable punctuation regression font", 68, -1, 0, 4, 1, 540);
        Object lines = ReflectionTestUtils.invokeMethod(renderer, "captionLines", segment, metrics);
        List<String> rendered = new ArrayList<>();
        for (boolean karaoke : List.of(false, true)) {
            TkGenerationTaskDO task = TkGenerationTaskDO.builder().subtitleFontSize("medium")
                    .subtitleStyle("classic_white").subtitleKaraokeEnabled(karaoke).build();
            Object style = ReflectionTestUtils.invokeMethod(renderer, "resolveStyle", task);
            String ass = ReflectionTestUtils.invokeMethod(renderer, "renderText", task, style, segment, lines,
                    karaoke ? "sweep" : "still", 100);
            assertNotNull(ass);
            rendered.add(ass.replaceAll("\\{[^}]*}", ""));
            if (karaoke) {
                assertTrue(ass.contains("{\\k20}{\\kf90}"), ass);
                assertTrue(ass.contains("{\\k30}{\\kf40}"), ass);
                assertTrue(ass.contains("{\\k20}{\\kf80}"), ass);
            }
        }
        assertEquals(first + "\\N乙 。丙丁戊己庚辛", rendered.get(0));
        assertEquals(rendered.get(0), rendered.get(1));
        assertEquals(List.of(first, "乙", "。丙丁戊己庚辛"), words.stream().map(TkSubtitleWord::getText).toList());
    }

    @Test void fontsUseRealSansAndSerifWithRegularMinimalWeight() throws Exception {
        assertEquals("Noto Sans CJK SC", style(render("medium", "classic_white", false, caption()))[1]);
        String[] brand = style(render("medium", "brand_minimal", false, caption()));
        assertEquals("Noto Serif CJK SC", brand[1]);
        assertEquals("0", brand[7]);
    }
    @Test void karaokeSweepsFromPlainIntoActiveAndKeywordWinsBothColors() throws Exception {
        String ass = render("medium", "classic_white", true, caption());
        assertEquals("&H007AF235", style(ass)[3]);
        assertEquals("&H00FFFFFF", style(ass)[4]);
        assertTrue(ass.contains("\\1c&H004DD8FF\\2c&H004DD8FF"));
        String plain = render("medium", "classic_white", false, caption());
        assertEquals("&H00FFFFFF", style(plain)[3]);
        assertFalse(plain.contains("\\kf"));
    }
    @Test void absoluteKaraokeOffsetsPreserveInitialAndInterwordGapsAcrossWraps() throws Exception {
        TkSubtitleSegment c = caption();
        c.setText("Hello useful wonderful world today");
        c.setWords(List.of(new TkSubtitleWord("Hello",2.3,2.8,false), new TkSubtitleWord("useful",3.4,3.8,false),
                new TkSubtitleWord("wonderful",4,4.2,false),new TkSubtitleWord("world",4.4,4.6,false),new TkSubtitleWord("today",4.7,4.9,false)));
        String ass=render("extra_large","tiktok_large",true,c);
        assertTrue(ass.contains("{\\k30}{\\kf50}"));
        assertTrue(ass.contains("{\\k60}{\\kf40}"));
        assertTrue(ass.contains("\\N"));
        assertTrue(ass.contains("{\\k20}{\\kf20}"));
    }
    @Test void invalidWordTimesCannotProduceKaraoke() throws Exception {
        TkSubtitleSegment c=caption(); c.setWords(List.of(new TkSubtitleWord("Hello",Double.NaN,3,false)));
        assertFalse(render("medium","classic_white",true,c).contains("\\kf"));
    }
    @Test void mismatchOnlyDisablesItsOwnAuthoredSegment() {
        TkSubtitleTimeline t=rebuild("Good fruit\nFresh daily", List.of("Good","wrong","Fresh","daily"));
        assertFalse(t.getSegments().get(0).getWordTimingReliable());
        assertTrue(t.getSegments().get(1).getWordTimingReliable());
        assertEquals("Good fruit",t.getSegments().get(0).getText());
    }
    @Test void phraseTimingAndEqualLengthSubstitutionsAreNeverExact() {
        assertFalse(rebuild("Good fruit",List.of("Bad","fruit")).getSegments().get(0).getWordTimingReliable());
        assertFalse(rebuild("Good fruit",List.of("Good fruit")).getSegments().get(0).getWordTimingReliable());
    }
    @Test void extraLargeTwoLineTopCaptionStaysInsideSafeRegion() {
        TkSubtitleTimeline t=new TkSubtitleTimeline();t.setSegments(List.of(caption(),caption()));
        TkSubtitleLayout l=new DefaultTkSubtitleLayoutService().layout(TkGenerationTaskDO.builder()
                .subtitlePositionMode("alternate").subtitleFontSize("extra_large").subtitleStyle("tiktok_large").build(),t,null);
        assertTrue(l.getSegments().get(1).getY() >= 380);
    }
    @Test void fallbackDiagnosticExplicitlyReportsDisabledKaraoke() throws Exception {
        cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties properties=new cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties();
        properties.getSubtitle().getAsr().setEnabled(false); properties.getSubtitle().setLeadSeconds(0D);
        properties.getSubtitle().setDetectLeadingSilenceEnabled(false);
        DefaultTkSubtitleTimelineService service=new DefaultTkSubtitleTimelineService();ReflectionTestUtils.setField(service,"generationProperties",properties);
        Path audio=dir.resolve("missing.wav");
        service.buildTimeline(TkGenerationTaskDO.builder().targetDuration(3).subtitleKaraokeEnabled(true).build(),
                "Good fruit",audio.toFile(),List.of());
        com.fasterxml.jackson.databind.JsonNode report=cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseTree(Files.readString(dir.resolve("subtitle-quality.json")));
        assertEquals("disabled",report.path("karaokeStatus").asText());
        assertFalse(report.path("karaokeReason").asText().isEmpty());
    }
    @Test void chineseAsrWordGroupsKeepTheirOriginalTimes() {
        TkSubtitleTimeline t=rebuild("清新水果\n每天新鲜",List.of("清新","水果","每天","新鲜"));
        assertTrue(t.getSegments().get(0).getWordTimingReliable());
        assertEquals(2,t.getSegments().get(0).getWords().size());
        assertEquals("清新",t.getSegments().get(0).getWords().get(0).getText());
        assertEquals(.7,t.getSegments().get(0).getWords().get(0).getEnd());
    }
    @Test void extraLargeEnglishTimelineSplitsBeforeAThirdLineIsNeeded() {
        String script="Wonderful products improve everyday comfort with breathable material and lasting support";
        TkGenerationTaskDO task=TkGenerationTaskDO.builder().subtitleFontSize("extra_large").subtitleStyle("tiktok_large").build();
        List<String> chunks=ReflectionTestUtils.invokeMethod(new DefaultTkSubtitleTimelineService(),"splitSentences",task,script);
        assertEquals(script,String.join(" ",chunks));
        for(String chunk:chunks) {
            int lines=1,width=0;
            for(String word:chunk.split(" ")) {
                if(width>0 && width+1+word.length()>13) {lines++;width=0;}
                width+=word.length()+(width>0?1:0);
            }
            assertTrue(lines<=2,"Extra large caption requires "+lines+" lines: "+chunk);
        }
    }
    @Test void finalAssFilterIncludesFontDirectoryAndEscapesSpecialPathCharacters() {
        java.io.File subtitle=new java.io.File("pause [probe],it's.ass");
        List<String> command=DefaultTkVideoRenderService.buildFinalRenderCommand("ffmpeg",new java.io.File("in.mp4"),null,
                null,.1,3,subtitle,new java.io.File("out.mp4"),"fast",0,"fonts [licensed],it's");
        String filter=command.get(command.indexOf("-vf")+1);
        assertTrue(filter.contains(":fontsdir="));
        assertTrue(filter.contains("\\[licensed\\]\\,it\\\\\\'s"));
        assertFalse(filter.contains("\\kt"));
    }
    @Test void emitReproducibleJavaAssSamples() throws Exception {
        String output=System.getProperty("tk.subtitle.samples");
        Path destination=output==null?dir:Path.of(output);Files.createDirectories(destination);
        for(String size:List.of("small","medium","large","extra_large")) {
        for(String style:List.of("classic_white","yellow_keyword","tiktok_large","promo_bold","clean_product","neon_pop",
                "yellow_story","price_flash","step_card","brand_minimal","comment_bubble")) {
            TkGenerationTaskDO task=TkGenerationTaskDO.builder().subtitleEnabled(true).subtitleFontSize(size)
                    .subtitleStyle(style).subtitlePositionMode("fixed_bottom").subtitleKaraokeEnabled(true)
                    .subtitleKeywordEnabled(true).subtitleActiveColor("#35F27A").subtitleKeywordColor("#FFD84D").build();
            List<TkSubtitleSegment> segments=new ArrayList<>();
            segments.add(sample("试试这个厚切芒果干。",List.of("试试","这个","厚切","芒果干","。"),25,30));
            segments.add(sample("甲乙丙丁戊己庚辛壬癸".repeat(3),
                    List.of("甲乙","丙丁","戊己","庚辛","壬癸","甲乙","丙丁","戊己","庚辛","壬癸",
                            "甲乙","丙丁","戊己","庚辛","壬癸"),31,39));
            TkSubtitleSegment plainScreenshot=sample("试试这个厚切芒果干。",List.of("试试","这个","厚切","芒果干","。"),40,45);
            plainScreenshot.setWordTimingReliable(false);segments.add(plainScreenshot);
            segments.add(sample("只选成熟芒果厚切烘干锁住自然果香",List.of("只选","成熟","芒果","厚切","烘干","锁住","自然","果香"),0,7));
            segments.add(sample("Fresh fruit daily comfort",List.of("Fresh","fruit","daily","comfort"),8,13));
            TkSubtitleSegment estimated=sample("时间不足时保留普通字幕",List.of("时间","不足","时","保留","普通","字幕"),14,20);
            estimated.setWordTimingReliable(false);segments.add(estimated);
            TkSubtitleSegment price = new TkSubtitleSegment("一斤装 39.8",21,24,"bottom_center",540,1450,
                    List.of(new TkSubtitleWord("39.",21,22,true),new TkSubtitleWord("8",22,23,true)));
            price.setWordTimingReliable(false);segments.add(price);
            TkSubtitleTimeline timeline=new TkSubtitleTimeline();timeline.setSegments(segments);
            Path file=destination.resolve("task-1-sample-"+size+"-"+style+".ass");
            renderer.render(task,new DefaultTkSubtitleLayoutService().layout(task,timeline,null),file.toFile());
            String ass=Files.readString(file);
            TkSubtitleSegment overflow = segments.get(1);
            assertTrue(DefaultTkAssSubtitleRenderService.canRenderKaraoke(overflow),
                    "The 31-39s overflow fixture must retain reliable word timing");
            String overflowEvent = ass.lines().filter(line -> line.startsWith("Dialogue: 0,0:00:31.00,0:00:39.00"))
                    .findFirst().orElseThrow();
            assertEquals(15, overflowEvent.split("\\Q{\\kf\\E", -1).length - 1, overflowEvent);
            assertTrue(ass.contains("{\\k40}{\\kf45}"));assertFalse(ass.contains("\\kt"));
            assertTrue(ass.contains("\\N"));assertTrue(ass.contains("Noto "));
            assertEquals("partial",TkSubtitleKaraokeQuality.inspect(task,timeline).getStatus());
        }
        }
        TkSubtitleSegment legacy=sample("Wonderful products improve everyday comfort with breathable material and lasting support",
                List.of("Wonderful","products","improve","everyday","comfort","with","breathable","material","and","lasting","support"),0,10);
        Path legacyFile=destination.resolve("task-1-sample-legacy-english-xl.ass");
        renderer.render(TkGenerationTaskDO.builder().subtitleFontSize("extra_large").subtitleStyle("tiktok_large")
                .subtitleKaraokeEnabled(true).build(),new TkSubtitleLayout(List.of(legacy)),legacyFile.toFile());
        String legacyAss=Files.readString(legacyFile);
        assertTrue(legacyAss.lines().filter(line->line.startsWith("Dialogue:")).count()>=2);
        assertFalse(legacyAss.contains("\\fscx18"));
        assertTrue(legacyAss.contains("Wonderful"));
        assertTrue(legacyAss.contains("support"));
    }
    @Test void emitPlainAndMissingFontFallbackSamples() throws Exception {
        String output = System.getProperty("tk.subtitle.samples");
        Path destination = output == null ? dir : Path.of(output);
        Files.createDirectories(destination);
        TkSubtitleSegment screenshot = sample("试试这个厚切芒果干。", List.of("试试", "这个", "厚切", "芒果干", "。"), 0, 5);
        TkGenerationTaskDO plain = TkGenerationTaskDO.builder().subtitleFontSize("large").subtitleStyle("classic_white")
                .subtitleKaraokeEnabled(false).build();
        renderer.render(plain, new TkSubtitleLayout(List.of(screenshot)),
                destination.resolve("task-1-sample-plain-large-classic.ass").toFile());
        new DefaultTkAssSubtitleRenderService().render(plain, new TkSubtitleLayout(List.of(screenshot)),
                destination.resolve("task-1-sample-font-fallback-large-classic.ass").toFile());
        String ass = Files.readString(destination.resolve("task-1-sample-plain-large-classic.ass"));
        assertFalse(ass.contains("\\kf"));
        assertFalse(ass.contains("\\N"));
    }

    TkSubtitleSegment sample(String text,List<String> units,double start,double end) {
        List<TkSubtitleWord> words=new ArrayList<>();
        double timeScale = Math.min(1D, (end - start) / (.85D + Math.max(0, units.size() - 1) * .7D));
        for(int i=0;i<units.size();i++)words.add(new TkSubtitleWord(units.get(i),
                start + (.4 + i * .7) * timeScale, start + (.85 + i * .7) * timeScale, i==2));
        return new TkSubtitleSegment(text,start,end,"bottom_center",540,1450,words);
    }
    TkSubtitleTimeline rebuild(String script,List<String> tokens) {
        List<TkSubtitleWord> words=new ArrayList<>();
        for(int i=0;i<tokens.size();i++) words.add(new TkSubtitleWord(tokens.get(i),i,i+.7,false));
        TkSubtitleTimeline asr=new TkSubtitleTimeline();asr.setAudioDuration(tokens.size());
        asr.setSegments(List.of(new TkSubtitleSegment(String.join(" ",tokens),0,tokens.size(),null,0,0,words)));
        return ReflectionTestUtils.invokeMethod(new DefaultTkSubtitleTimelineService(),"rebuildExactTimelineWithScriptText",
                TkGenerationTaskDO.builder().targetLanguage("en-us").build(),script,asr,Collections.emptyList());
    }
}
