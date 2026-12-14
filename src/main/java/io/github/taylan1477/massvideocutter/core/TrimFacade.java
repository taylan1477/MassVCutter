package io.github.taylan1477.massvideocutter.core;

import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import io.github.taylan1477.massvideocutter.core.ffmpeg.MultiSegmentCutter;
import io.github.taylan1477.massvideocutter.core.ffmpeg.SmartCutEngine;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.util.AppSettings;

import java.util.List;
import java.util.function.Supplier;

public class TrimFacade {
    private final FFmpegWrapper ffmpegWrapper;
    private final SmartCutEngine smartCutEngine;
    private final Supplier<Boolean> smartCutSupplier;

    public TrimFacade() {
        this(
                new FFmpegWrapper(),
                new SmartCutEngine(),
                () -> AppSettings.getInstance().isSmartCutEnabled()
        );
    }

    public TrimFacade(
            FFmpegWrapper ffmpegWrapper,
            SmartCutEngine smartCutEngine,
            Supplier<Boolean> smartCutSupplier) {
        this.ffmpegWrapper = ffmpegWrapper != null ? ffmpegWrapper : new FFmpegWrapper();
        this.smartCutEngine = smartCutEngine != null ? smartCutEngine : new SmartCutEngine();
        this.smartCutSupplier = smartCutSupplier != null ? smartCutSupplier : () -> false;
    }

    public boolean trimVideo(String inputPath, String outputPath, double startSeconds, double endSeconds) {
        return trimVideo(inputPath, outputPath, startSeconds, endSeconds,
                Boolean.TRUE.equals(smartCutSupplier.get()));
    }

    public boolean trimVideo(
            String inputPath,
            String outputPath,
            double startSeconds,
            double endSeconds,
            boolean smartCut) {
        if (smartCut) {
            if (!Double.isFinite(startSeconds) || !Double.isFinite(endSeconds) || endSeconds <= startSeconds) {
                return false;
            }
            return smartCutEngine.smartCut(
                    inputPath,
                    outputPath,
                    List.of(new SegmentCalculator.TimeRange(Math.max(0.0, startSeconds), endSeconds))
            );
        }
        String start = formatSeconds(startSeconds);
        String duration = formatSeconds(endSeconds - startSeconds);
        return ffmpegWrapper.trimVideo(inputPath, outputPath, start, duration);
    }

    public boolean trimMultiSegment(
            String inputPath,
            String outputPath,
            double totalDuration,
            List<SkipSegment> skipSegments) {
        return trimMultiSegment(inputPath, outputPath, totalDuration, skipSegments,
                Boolean.TRUE.equals(smartCutSupplier.get()));
    }

    public boolean trimMultiSegment(
            String inputPath,
            String outputPath,
            double totalDuration,
            List<SkipSegment> skipSegments,
            boolean smartCut) {
        List<SegmentCalculator.TimeRange> kept = SegmentCalculator.computeKeptRanges(totalDuration, skipSegments);
        if (kept.isEmpty()) {
            return false;
        }
        if (smartCut) {
            return smartCutEngine.smartCut(inputPath, outputPath, kept);
        }
        if (kept.size() == 1) {
            SegmentCalculator.TimeRange single = kept.get(0);
            return trimVideo(inputPath, outputPath, single.start(), single.end(), false);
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
