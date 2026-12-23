package cn.iocoder.yudao.module.tk.service.generation.pipeline;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkGenerationTaskDO;
import java.util.LinkedHashMap;
import java.util.Map;

final class TkSubtitleChecks {
    private TkSubtitleChecks() { }

    static Map<String, Integer> inspect(TkGenerationTaskDO task, TkSubtitleLayout layout, TkSubtitleKaraokeQuality timing) {
        Map<String, Integer> checks = new LinkedHashMap<>();
        String expected = TkNativeOpeningSupport.resolveNarrationScript(task.getScriptText(),
                task.getSegmentTimeline(), task.getOpeningProcessMode());
        StringBuilder visible = new StringBuilder();
        int timingIssues = 0;
        double previousEnd = 0;
        for (TkSubtitleSegment caption : layout.getSegments()) {
            visible.append(caption.getText());
            if (caption.getStart() < previousEnd - 0.05 || caption.getEnd() <= caption.getStart()) timingIssues++;
            previousEnd = caption.getEnd();
        }
        if (expected != null && !expected.trim().isEmpty()) {
            checks.put("scriptMatch", expected.replaceAll("(?U)\\s+", "").equals(visible.toString().replaceAll("(?U)\\s+", "")) ? 1 : 0);
        }
        checks.put("timingCoverage", (int) Math.round(1000 * timing.getReliableSpokenTextCoverage()));
        checks.put("segments", timing.getTotalSegments());
        checks.put("uncertain", timing.getTotalSegments() - timing.getReliableSegments());
        checks.put("timingIssues", timingIssues);
        checks.put("fitted", layout.getFittedSegments());
        checks.put("minimumScale", layout.getMinimumScale());
        if (layout.getPossibleObstructions() != null) checks.put("obstructions", layout.getPossibleObstructions());
        return checks;
    }
}
