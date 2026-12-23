package cn.iocoder.yudao.module.tk.service.generation.pipeline;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Data
@NoArgsConstructor
public class TkSubtitleLayout {

    private List<TkSubtitleSegment> segments = new ArrayList<>();
    private int fittedSegments;
    private int minimumScale = 100;
    private Integer possibleObstructions;

    public TkSubtitleLayout(List<TkSubtitleSegment> segments) {
        this.segments = segments;
    }

    void recordFit(int scale) {
        fittedSegments++;
        minimumScale = Math.min(minimumScale, scale);
    }

}
