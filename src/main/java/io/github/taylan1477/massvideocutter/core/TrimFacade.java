package io.github.taylan1477.massvideocutter.core;

import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import io.github.taylan1477.massvideocutter.core.ffmpeg.MultiSegmentCutter;
import io.github.taylan1477.massvideocutter.model.SkipSegment;

import java.util.List;

public class TrimFacade {
    private final FFmpegWrapper ffmpegWrapper;

    public TrimFacade() {
        this.ffmpegWrapper = new FFmpegWrapper();
    }

    public boolean trimVideo(String inputPath, String outputPath, double startSeconds, double endSeconds) {
        String start = formatSeconds(startSeconds);
        String duration = formatSeconds(endSeconds - startSeconds);
        return ffmpegWrapper.trimVideo(inputPath, outputPath, start, duration);
    }

    public boolean trimMultiSegment(
            String inputPath,
            String outputPath,
            double totalDuration,
            List<SkipSegment> skipSegments) {
        List<SegmentCalculator.TimeRange> kept = SegmentCalculator.computeKeptRanges(totalDuration, skipSegments);
        if (kept.isEmpty()) {
            return false;
        }
        if (kept.size() == 1) {
            SegmentCalculator.TimeRange single = kept.get(0);
            return trimVideo(inputPath, outputPath, single.start(), single.end());
        }
        return new MultiSegmentCutter().cutSegments(inputPath, outputPath, kept);
    }

    private String formatSeconds(double seconds) {
        int total = (int) seconds;
        int h = total / 3600;
        int m = (total % 3600) / 60;
        int s = total % 60;
        return String.format("%02d:%02d:%02d", h, m, s);
    }
}
