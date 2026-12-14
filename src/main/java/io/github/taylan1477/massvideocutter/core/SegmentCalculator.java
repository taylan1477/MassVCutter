package io.github.taylan1477.massvideocutter.core;

import io.github.taylan1477.massvideocutter.model.SkipSegment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure interval math converting skipped regions (Cold Open + OP + ED + Post-Credits)
 * into contiguous kept {@link TimeRange} slices.
 */
public final class SegmentCalculator {

    public static final double MERGE_GAP_SEC = 0.25;
    public static final double MIN_KEPT_SLICE_SEC = 0.5;
    public static final double MIN_PRESERVE_EDGE_SEC = 5.0;

    public record TimeRange(double start, double end) {
        public double duration() {
            return Math.max(0.0, end - start);
        }
    }

    private SegmentCalculator() {}

    public static List<TimeRange> computeKeptRanges(double totalDuration, List<SkipSegment> skipSegments) {
        if (!Double.isFinite(totalDuration) || totalDuration <= 0.0) {
            return List.of();
        }
        if (skipSegments == null || skipSegments.isEmpty()) {
            return List.of(new TimeRange(0.0, totalDuration));
        }

        List<TimeRange> validSkips = new ArrayList<>();
        for (SkipSegment seg : skipSegments) {
            if (seg == null || !Double.isFinite(seg.start()) || !Double.isFinite(seg.end())) {
                continue;
            }
            double s = Math.max(0.0, Math.min(totalDuration, seg.start()));
            double e = Math.max(0.0, Math.min(totalDuration, seg.end()));
            if (e > s) {
                validSkips.add(new TimeRange(s, e));
            }
        }

        if (validSkips.isEmpty()) {
            return List.of(new TimeRange(0.0, totalDuration));
        }

        validSkips.sort(Comparator.comparingDouble(TimeRange::start).thenComparingDouble(TimeRange::end));

        List<TimeRange> mergedSkips = new ArrayList<>();
        TimeRange current = validSkips.get(0);
        for (int i = 1; i < validSkips.size(); i++) {
            TimeRange next = validSkips.get(i);
            if (next.start() <= current.end() + MERGE_GAP_SEC) {
                current = new TimeRange(current.start(), Math.max(current.end(), next.end()));
            } else {
                mergedSkips.add(current);
                current = next;
            }
        }
        mergedSkips.add(current);

        List<TimeRange> kept = new ArrayList<>();
        double cursor = 0.0;
        for (TimeRange skip : mergedSkips) {
            if (skip.start() - cursor >= MIN_KEPT_SLICE_SEC) {
                kept.add(new TimeRange(cursor, skip.start()));
            }
            cursor = Math.max(cursor, skip.end());
        }
        if (totalDuration - cursor >= MIN_KEPT_SLICE_SEC) {
            kept.add(new TimeRange(cursor, totalDuration));
        }

        return List.copyOf(kept);
    }

    public static List<SkipSegment> fromIntroOutro(VolumeAnalyzer.IntroOutroResult result) {
        if (result == null || !Double.isFinite(result.videoDuration) || result.videoDuration <= 0.0) {
            return List.of();
        }
        double total = result.videoDuration;
        List<SkipSegment> segments = new ArrayList<>();

        if (result.introEnd > result.introStart && result.introEnd > 0.0) {
            double introStart = Math.max(0.0, result.introStart);
            double effectiveIntroStart = introStart >= MIN_PRESERVE_EDGE_SEC ? introStart : 0.0;
            double introEnd = Math.min(total, result.introEnd);
            if (introEnd > effectiveIntroStart) {
                segments.add(new SkipSegment(effectiveIntroStart, introEnd, SkipSegment.SegmentType.OP));
            }
        }

        if (result.outroStart > 0.0 && result.outroEnd > result.outroStart) {
            double outroStart = Math.max(0.0, Math.min(total, result.outroStart));
            double outroEnd = Math.min(total, result.outroEnd);
            double effectiveOutroEnd = (total - outroEnd) >= MIN_PRESERVE_EDGE_SEC ? outroEnd : total;
            if (effectiveOutroEnd > outroStart) {
                segments.add(new SkipSegment(outroStart, effectiveOutroEnd, SkipSegment.SegmentType.ED));
            }
        }

        return List.copyOf(segments);
    }

    public static double totalSkippedSeconds(double totalDuration, List<SkipSegment> skipSegments) {
        if (!Double.isFinite(totalDuration) || totalDuration <= 0.0) {
            return 0.0;
        }
        List<TimeRange> kept = computeKeptRanges(totalDuration, skipSegments);
        double keptSum = 0.0;
        for (TimeRange range : kept) {
            keptSum += range.duration();
        }
        return Math.max(0.0, totalDuration - keptSum);
    }
}
