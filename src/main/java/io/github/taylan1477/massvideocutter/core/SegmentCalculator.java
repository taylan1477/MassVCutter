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

    /**
     * Normalizes leading {@code <= 5s} black/silent dead zones before an OP segment
     * to {@code 0.0} and trailing {@code <= 5s} tails after an ED segment to {@code totalDuration}.
     */
    public static List<SkipSegment> normalizeDeadZones(double totalDuration, List<SkipSegment> skipSegments) {
        if (!Double.isFinite(totalDuration) || totalDuration <= 0.0 || skipSegments == null || skipSegments.isEmpty()) {
            return List.of();
        }
        List<SkipSegment> cleaned = new ArrayList<>();
        for (SkipSegment seg : skipSegments) {
            if (seg == null || !Double.isFinite(seg.start()) || !Double.isFinite(seg.end())) {
                continue;
            }
            double s = Math.max(0.0, Math.min(totalDuration, seg.start()));
            double e = Math.max(0.0, Math.min(totalDuration, seg.end()));
            if (e > s) {
                cleaned.add(new SkipSegment(s, e, seg.type()));
            }
        }
        if (cleaned.isEmpty()) {
            return List.of();
        }
        cleaned.sort(Comparator.comparingDouble(SkipSegment::start).thenComparingDouble(SkipSegment::end));

        SkipSegment first = cleaned.get(0);
        if (first.type() == SkipSegment.SegmentType.OP && first.start() > 0.0 && first.start() <= MIN_PRESERVE_EDGE_SEC) {
            cleaned.set(0, new SkipSegment(0.0, first.end(), first.type()));
        }

        int lastIdx = cleaned.size() - 1;
        SkipSegment last = cleaned.get(lastIdx);
        double trailingGap = totalDuration - last.end();
        if (last.type() == SkipSegment.SegmentType.ED && trailingGap > 0.0 && trailingGap <= MIN_PRESERVE_EDGE_SEC) {
            cleaned.set(lastIdx, new SkipSegment(last.start(), totalDuration, last.type()));
        }

        return List.copyOf(cleaned);
    }

    public static List<TimeRange> computeKeptRanges(double totalDuration, List<SkipSegment> skipSegments) {
        if (!Double.isFinite(totalDuration) || totalDuration <= 0.0) {
            return List.of();
        }
        if (skipSegments == null || skipSegments.isEmpty()) {
            return List.of(new TimeRange(0.0, totalDuration));
        }

        List<SkipSegment> normalized = normalizeDeadZones(totalDuration, skipSegments);
        if (normalized.isEmpty()) {
            return List.of(new TimeRange(0.0, totalDuration));
        }

        List<TimeRange> validSkips = new ArrayList<>(normalized.size());
        for (SkipSegment seg : normalized) {
            validSkips.add(new TimeRange(seg.start(), seg.end()));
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
            double effectiveIntroStart = introStart > MIN_PRESERVE_EDGE_SEC ? introStart : 0.0;
            double introEnd = Math.min(total, result.introEnd);
            if (introEnd > effectiveIntroStart) {
                segments.add(new SkipSegment(effectiveIntroStart, introEnd, SkipSegment.SegmentType.OP));
            }
        }

        if (result.outroStart > 0.0 && result.outroEnd > result.outroStart) {
            double outroStart = Math.max(0.0, Math.min(total, result.outroStart));
            double outroEnd = Math.min(total, result.outroEnd);
            double effectiveOutroEnd = (total - outroEnd) > MIN_PRESERVE_EDGE_SEC ? outroEnd : total;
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

    /**
     * Parses a user-entered timestamp into seconds.
     * Supports plain seconds ({@code 90}, {@code 90.5}, {@code 90,5}),
     * {@code mm:ss(.ms)} ({@code 21:40}, {@code 01:30.5}), and
     * {@code hh:mm:ss(.ms)} ({@code 1:02:15}).
     *
     * @return non-negative seconds, or {@link Double#NaN} if invalid.
     */
    public static double parseTimestamp(String input) {
        if (input == null) {
            return Double.NaN;
        }
        String normalized = input.trim().replace(',', '.');
        if (normalized.isEmpty()) {
            return Double.NaN;
        }

        String[] parts = normalized.split(":", -1);
        try {
            if (parts.length == 1) {
                double sec = Double.parseDouble(parts[0]);
                return (Double.isFinite(sec) && sec >= 0.0) ? sec : Double.NaN;
            }
            if (parts.length == 2) {
                if (parts[0].isEmpty() || parts[1].isEmpty()) {
                    return Double.NaN;
                }
                int minutes = Integer.parseInt(parts[0]);
                double seconds = Double.parseDouble(parts[1]);
                if (minutes < 0 || !Double.isFinite(seconds) || seconds < 0.0 || seconds >= 60.0) {
                    return Double.NaN;
                }
                return minutes * 60.0 + seconds;
            }
            if (parts.length == 3) {
                if (parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
                    return Double.NaN;
                }
                int hours = Integer.parseInt(parts[0]);
                int minutes = Integer.parseInt(parts[1]);
                double seconds = Double.parseDouble(parts[2]);
                if (hours < 0 || minutes < 0 || minutes >= 60
                        || !Double.isFinite(seconds) || seconds < 0.0 || seconds >= 60.0) {
                    return Double.NaN;
                }
                return hours * 3600.0 + minutes * 60.0 + seconds;
            }
            return Double.NaN;
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }
}
