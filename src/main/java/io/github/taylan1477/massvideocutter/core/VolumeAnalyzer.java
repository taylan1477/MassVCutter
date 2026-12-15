package io.github.taylan1477.massvideocutter.core;

import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Analyzes audio volume levels to detect anime intro/outro segments.
 * Uses hardware acceleration when available.
 */
public class VolumeAnalyzer {

    private static final Logger logger = LoggerFactory.getLogger(VolumeAnalyzer.class);

    // Configuration
    private static final int MIN_SEGMENT_DURATION = 50;            // Minimum intro/outro duration
    private static final int INTRO_SEARCH_LIMIT = 180;             // Search in first 3 min
    private static final int OUTRO_SEARCH_LIMIT = 180;             // Search in last 3 min
    private static final int GAP_TOLERANCE = 10;                   // Allow 10s gaps
    private static final double THRESHOLD_OFFSET_DB = 10.0;        // Threshold = max - 10dB

    private static final int PROBE_TIMEOUT_SECONDS = 30;
    private static final int VOLUME_EXTRACT_TIMEOUT_SECONDS = 180;

    /**
     * Get video duration using ffprobe
     */
    public static double getVideoDuration(String videoPath) throws Exception {
        List<String> cmd = List.of(
                FFmpegWrapper.getFfprobePath(),
                "-v", "error",
                "-protocol_whitelist", "file,pipe",
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                videoPath
        );

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process process = pb.start();

        String duration = "";
        try {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                duration = reader.readLine();
                while (reader.readLine() != null) {
                    // Drain remaining lines to avoid pipe buffer deadlock
                }
            }
            if (!process.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("ffprobe duration probe timed out after " + PROBE_TIMEOUT_SECONDS + "s");
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }

        return (duration != null && !duration.isEmpty()) ? Double.parseDouble(duration.trim()) : 0;
    }

    /**
     * Extract volume levels using optimized FFmpeg settings.
     * Uses multi-threading for faster processing.
     */
    public List<Double> extractVolumeLevels(String videoPath, double videoDuration) throws Exception {
        List<Double> allSamples = new ArrayList<>();

        // Optimized FFmpeg command with multi-threading
        List<String> cmd = List.of(
                FFmpegWrapper.getExecutablePath(),
                "-protocol_whitelist", "file,pipe",
                "-threads", "0",              // Use all CPU threads
                "-i", videoPath,
                "-vn",                        // Skip video processing (faster)
                "-af", "astats=metadata=1:reset=1,ametadata=print:key=lavfi.astats.Overall.RMS_level",
                "-f", "null", "-"
        );

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process process = pb.start();

        try {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.contains("RMS_level=")) {
                        try {
                            String[] parts = line.split("RMS_level=");
                            if (parts.length >= 2) {
                                String value = parts[1].trim();
                                if (!value.equals("-inf") && !value.isEmpty()) {
                                    allSamples.add(Double.parseDouble(value));
                                } else {
                                    allSamples.add(-100.0);
                                }
                            }
                        } catch (Exception e) {
                            allSamples.add(-100.0);
                        }
                    }
                }
            }
            if (!process.waitFor(VOLUME_EXTRACT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                logger.warn("FFmpeg volume extraction timed out after {}s for {}", VOLUME_EXTRACT_TIMEOUT_SECONDS, videoPath);
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }

        if (allSamples.isEmpty() || videoDuration <= 0) return allSamples;

        // Downsample to 1 value per second
        double samplesPerSecond = allSamples.size() / videoDuration;
        List<Double> perSecond = new ArrayList<>();
        int targetSeconds = (int) Math.ceil(videoDuration);

        for (int sec = 0; sec < targetSeconds; sec++) {
            int startIdx = (int) (sec * samplesPerSecond);
            int endIdx = Math.min((int) ((sec + 1) * samplesPerSecond), allSamples.size());
            if (startIdx >= allSamples.size()) break;

            double sum = 0;
            int count = 0;
            for (int i = startIdx; i < endIdx; i++) {
                sum += allSamples.get(i);
                count++;
            }
            perSecond.add(count > 0 ? sum / count : -100.0);
        }

        return perSecond;
    }

    /**
     * Find loudest segment in range - IMPROVED for outro detection
     */
    private HighVolumeSegment findLoudestSegment(List<Double> levels, int rangeStart, int rangeEnd, String segmentType) {
        if (rangeEnd > levels.size()) rangeEnd = levels.size();
        if (rangeStart < 0) rangeStart = 0;
        if (rangeStart >= rangeEnd) return null;

        // Find max and average volume in range
        double maxVolume = -200;
        double sumVolume = 0;
        int countAboveSilence = 0;
        
        for (int i = rangeStart; i < rangeEnd; i++) {
            double level = levels.get(i);
            if (level > maxVolume) maxVolume = level;
            if (level > -90) {  // Not silence
                sumVolume += level;
                countAboveSilence++;
            }
        }

        double avgVolume = countAboveSilence > 0 ? sumVolume / countAboveSilence : -100;
        
        // For outro: use stricter threshold if max is very close to average
        double threshold;
        if (segmentType.equals("OUTRO") && (maxVolume - avgVolume) < 5) {
            // Low dynamic range - use a fixed offset from max
            threshold = maxVolume - 8;
        } else {
            threshold = maxVolume - THRESHOLD_OFFSET_DB;
        }

        logger.debug("{} range {}s-{}s: max={:.1f}dB, avg={:.1f}dB, threshold={:.1f}dB",
                segmentType, rangeStart, rangeEnd,
                maxVolume, avgVolume, threshold);

        // Find segments
        List<HighVolumeSegment> segments = new ArrayList<>();
        int segStart = -1;
        int segEnd = -1;
        int gapCount = 0;

        for (int i = rangeStart; i < rangeEnd; i++) {
            if (levels.get(i) > threshold) {
                if (segStart == -1) segStart = i;
                segEnd = i;
                gapCount = 0;
            } else if (segStart != -1) {
                gapCount++;
                if (gapCount > GAP_TOLERANCE) {
                    int duration = segEnd - segStart;
                    if (duration >= MIN_SEGMENT_DURATION) {
                        segments.add(new HighVolumeSegment(segStart, segEnd, duration));
                    }
                    segStart = -1;
                    segEnd = -1;
                    gapCount = 0;
                }
            }
        }

        if (segStart != -1 && segEnd != -1 && (segEnd - segStart) >= MIN_SEGMENT_DURATION) {
            segments.add(new HighVolumeSegment(segStart, segEnd, segEnd - segStart));
        }

        // If no segments found with strict criteria, try relaxed (30s minimum)
        if (segments.isEmpty()) {
            logger.debug("No {}s+ {} segment found, trying 30s...", MIN_SEGMENT_DURATION, segmentType);
            return findSegmentRelaxed(levels, rangeStart, rangeEnd, threshold, 30);
        }

        // Return longest segment
        HighVolumeSegment best = segments.stream()
                .max((a, b) -> Integer.compare(a.durationSeconds, b.durationSeconds))
                .orElse(null);

        if (best != null) {
            logger.debug("{} found: {}s - {}s ({}s)", segmentType,
                    best.startSecond, best.endSecond, best.durationSeconds);
        }

        return best;
    }

    private HighVolumeSegment findSegmentRelaxed(List<Double> levels, int start, int end, double threshold, int minDur) {
        List<HighVolumeSegment> segments = new ArrayList<>();
        int segStart = -1, segEnd = -1, gapCount = 0;

        for (int i = start; i < end; i++) {
            if (levels.get(i) > threshold) {
                if (segStart == -1) segStart = i;
                segEnd = i;
                gapCount = 0;
            } else if (segStart != -1) {
                gapCount++;
                if (gapCount > GAP_TOLERANCE) {
                    if ((segEnd - segStart) >= minDur) {
                        segments.add(new HighVolumeSegment(segStart, segEnd, segEnd - segStart));
                    }
                    segStart = -1; segEnd = -1; gapCount = 0;
                }
            }
        }

        if (segStart != -1 && (segEnd - segStart) >= minDur) {
            segments.add(new HighVolumeSegment(segStart, segEnd, segEnd - segStart));
        }

        return segments.stream().max((a, b) -> Integer.compare(a.durationSeconds, b.durationSeconds)).orElse(null);
    }

    /**
     * Detect intro/outro - main method
     */
    public IntroOutroResult detectIntroOutro(String videoPath) throws Exception {
        String fileName = videoPath.substring(videoPath.lastIndexOf("\\") + 1);
        logger.info("Analyzing: {}", fileName);

        double videoDuration = getVideoDuration(videoPath);
        if (videoDuration <= 0) {
            logger.error("Could not get duration for: {}", fileName);
            return null;
        }

        logger.info("Duration: {:.0f}s", videoDuration);

        List<Double> levels = extractVolumeLevels(videoPath, videoDuration);
        if (levels.isEmpty()) {
            logger.error("No volume data for: {}", fileName);
            return null;
        }

        // Find INTRO
        HighVolumeSegment intro = findLoudestSegment(levels, 0, Math.min(INTRO_SEARCH_LIMIT, levels.size()), "INTRO");

        // Find OUTRO
        HighVolumeSegment outro = null;
        int outroStart = levels.size() - OUTRO_SEARCH_LIMIT;
        if (outroStart > INTRO_SEARCH_LIMIT) {
            outro = findLoudestSegment(levels, outroStart, levels.size(), "OUTRO");
            
            // Validate outro doesn't overlap intro
            if (outro != null && intro != null && outro.startSecond <= intro.endSecond + 60) {
                logger.debug("OUTRO too close to INTRO, ignoring");
                outro = null;
            }
        }

        // Calculate trim points (absorb <= 5s leading silent/black dead zones into OP)
        double normalizedIntroStart = (intro != null && intro.startSecond <= SegmentCalculator.MIN_PRESERVE_EDGE_SEC)
                ? 0.0
                : (intro != null ? intro.startSecond : -1);
        double trimStart = intro != null ? intro.endSecond + 2 : 0;
        double trimEnd = outro != null ? outro.startSecond - 2 : videoDuration;

        logger.info("=== RESULT for {} ===", fileName);
        logger.info("INTRO: {}", intro != null ? normalizedIntroStart + "s-" + intro.endSecond + "s" : "N/A");
        logger.info("OUTRO: {}", outro != null ? outro.startSecond + "s-" + outro.endSecond + "s" : "N/A");
        logger.info("TRIM: {:.0f}s - {:.0f}s", trimStart, trimEnd);

        return new IntroOutroResult(
                normalizedIntroStart,
                intro != null ? intro.endSecond : -1,
                outro != null ? outro.startSecond : -1,
                outro != null ? outro.endSecond : -1,
                trimStart, trimEnd, videoDuration
        );
    }

    // Data Classes
    public static class HighVolumeSegment {
        public final int startSecond;
        public final int endSecond;
        public final int durationSeconds;
        public HighVolumeSegment(int start, int end, int duration) {
            this.startSecond = start;
            this.endSecond = end;
            this.durationSeconds = duration;
        }
    }

    public static class IntroOutroResult {
        public final double introStart;
        public final double introEnd;
        public final double outroStart;
        public final double outroEnd;
        public final double recommendedTrimStart;
        public final double recommendedTrimEnd;
        public final double videoDuration;

        public IntroOutroResult(double introStart, double introEnd, double outroStart, double outroEnd,
                                double trimStart, double trimEnd, double videoDuration) {
            this.introStart = introStart;
            this.introEnd = introEnd;
            this.outroStart = outroStart;
            this.outroEnd = outroEnd;
            this.recommendedTrimStart = trimStart;
            this.recommendedTrimEnd = trimEnd;
            this.videoDuration = videoDuration;
        }
    }
}
