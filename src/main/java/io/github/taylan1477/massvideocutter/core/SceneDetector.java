package io.github.taylan1477.massvideocutter.core;

import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects intro and outro transition boundaries via FFmpeg scene-change detection
 * ({@code select='gt(scene,0.35)',showinfo}).
 */
public class SceneDetector {

    private static final Logger logger = LoggerFactory.getLogger(SceneDetector.class);

    private static final double SCENE_THRESHOLD = 0.35;
    private static final long PROCESS_TIMEOUT_MINUTES = 10;

    private static final double INTRO_MIN_BOUNDARY_SECONDS = 15.0;
    private static final double INTRO_MAX_BOUNDARY_SECONDS = 210.0;
    private static final double OUTRO_WINDOW_OFFSET_SECONDS = 210.0;
    private static final double OUTRO_END_MARGIN_SECONDS = 10.0;

    private static final double MAX_INTRA_CLUSTER_GAP_SECONDS = 15.0;
    private static final int MIN_CLUSTER_CUTS = 3;

    private static final Pattern PTS_TIME_PATTERN = Pattern.compile(
            "pts_time:\\s*(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)"
    );

    /**
     * Analyzes video scene cuts using FFmpeg and infers intro/outro trim boundaries.
     *
     * @param videoPath Input video file path
     * @return Detected intro/outro boundaries and recommended trim range, or {@code null} on failure
     * @throws Exception if duration probing or process execution fails
     */
    public VolumeAnalyzer.IntroOutroResult detectIntroOutro(String videoPath) throws Exception {
        if (videoPath == null || videoPath.isBlank()) {
            logger.warn("Video path cannot be null or blank");
            return null;
        }

        double videoDuration = VolumeAnalyzer.getVideoDuration(videoPath);
        if (!Double.isFinite(videoDuration) || videoDuration <= 0.0) {
            logger.error("Could not get valid duration for: {}", videoPath);
            return null;
        }

        List<String> cmd = List.of(
                FFmpegWrapper.getExecutablePath(),
                "-protocol_whitelist", "file,pipe",
                "-threads", "0",
                "-i", videoPath,
                "-vf", "select='gt(scene," + SCENE_THRESHOLD + ")',showinfo",
                "-an",
                "-f", "null",
                "-"
        );

        logger.info("Running scene detection for: {}", videoPath);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);

        Process process = pb.start();
        StringBuilder showInfoLines = new StringBuilder();
        StringBuilder lastOutput = new StringBuilder();

        try {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.contains("pts_time:")) {
                        showInfoLines.append(line).append('\n');
                    }
                    if (lastOutput.length() > 2000) {
                        lastOutput.delete(0, lastOutput.length() - 1000);
                    }
                    lastOutput.append(line).append('\n');
                }
            }

            boolean finished = process.waitFor(PROCESS_TIMEOUT_MINUTES, TimeUnit.MINUTES);
            if (!finished) {
                logger.error("FFmpeg scene detection timed out after {} minutes for: {}",
                        PROCESS_TIMEOUT_MINUTES, videoPath);
                process.destroyForcibly();
                return null;
            }

            int exitCode = process.exitValue();
            if (exitCode != 0) {
                logger.warn("FFmpeg scene detection exited with code {} for {}:\n{}",
                        exitCode, videoPath, lastOutput);
                return null;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.error("Interrupted while running scene detection for: {}", videoPath, e);
            return null;
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }

        List<Double> sceneTimestamps = parseShowInfoTimestamps(showInfoLines.toString());
        logger.info("Detected {} scene cut timestamps for {}", sceneTimestamps.size(), videoPath);
        return inferIntroOutro(sceneTimestamps, videoDuration);
    }

    /**
     * Extracts finite non-negative {@code pts_time:<double>} timestamps from FFmpeg {@code showinfo} output.
     *
     * @param ffmpegOutput Raw FFmpeg stderr/stdout output
     * @return List of parsed timestamps in seconds
     */
    public static List<Double> parseShowInfoTimestamps(String ffmpegOutput) {
        List<Double> timestamps = new ArrayList<>();
        if (ffmpegOutput == null || ffmpegOutput.isBlank()) {
            return timestamps;
        }

        String[] lines = ffmpegOutput.split("\\R");
        for (String line : lines) {
            Matcher matcher = PTS_TIME_PATTERN.matcher(line);
            if (matcher.find()) {
                try {
                    double ptsTime = Double.parseDouble(matcher.group(1));
                    if (Double.isFinite(ptsTime) && ptsTime >= 0.0) {
                        timestamps.add(ptsTime);
                    }
                } catch (NumberFormatException e) {
                    logger.debug("Ignoring unparseable pts_time in line: {}", line);
                }
            }
        }
        return timestamps;
    }

    /**
     * Infers intro and outro boundaries from sorted/unsorted scene-cut timestamps.
     *
     * @param sceneTimestamps Detected scene-cut timestamps in seconds
     * @param durationSeconds Total video duration in seconds
     * @return {@link VolumeAnalyzer.IntroOutroResult} with detected bounds, or {@code null} if duration is invalid
     */
    public static VolumeAnalyzer.IntroOutroResult inferIntroOutro(List<Double> sceneTimestamps, double durationSeconds) {
        if (!Double.isFinite(durationSeconds) || durationSeconds <= 0.0) {
            return null;
        }

        if (sceneTimestamps == null || sceneTimestamps.isEmpty()) {
            return new VolumeAnalyzer.IntroOutroResult(-1, -1, -1, -1, 0.0, durationSeconds, durationSeconds);
        }

        List<Double> sorted = new ArrayList<>(sceneTimestamps.size());
        for (Double ts : sceneTimestamps) {
            if (ts != null && Double.isFinite(ts) && ts >= 0.0 && ts <= durationSeconds) {
                sorted.add(ts);
            }
        }

        if (sorted.isEmpty()) {
            return new VolumeAnalyzer.IntroOutroResult(-1, -1, -1, -1, 0.0, durationSeconds, durationSeconds);
        }

        sorted.sort(Double::compareTo);
        List<SceneCluster> clusters = buildClusters(sorted, durationSeconds);

        SceneCluster introCluster = findIntroCluster(clusters, durationSeconds);
        double introEnd = introCluster != null ? introCluster.end : -1.0;
        SceneCluster outroCluster = findOutroCluster(clusters, durationSeconds, introEnd);

        double introStart = introCluster != null ? introCluster.start : -1.0;
        double outroStart = outroCluster != null ? outroCluster.start : -1.0;
        double outroEnd = outroCluster != null ? outroCluster.end : -1.0;

        double trimStart = introCluster != null ? introCluster.end : 0.0;
        double trimEnd = outroCluster != null ? outroCluster.start : durationSeconds;

        return new VolumeAnalyzer.IntroOutroResult(
                introStart, introEnd,
                outroStart, outroEnd,
                trimStart, trimEnd,
                durationSeconds
        );
    }

    private static List<SceneCluster> buildClusters(List<Double> sorted, double durationSeconds) {
        List<SceneCluster> clusters = new ArrayList<>();
        double clusterStart = sorted.get(0);
        double clusterEnd = sorted.get(0);
        int count = 1;
        double gapBefore = clusterStart;

        for (int i = 1; i < sorted.size(); i++) {
            double current = sorted.get(i);
            double gap = current - clusterEnd;
            if (gap <= MAX_INTRA_CLUSTER_GAP_SECONDS) {
                clusterEnd = current;
                count++;
            } else {
                clusters.add(new SceneCluster(clusterStart, clusterEnd, count, gapBefore, gap));
                gapBefore = gap;
                clusterStart = current;
                clusterEnd = current;
                count = 1;
            }
        }

        clusters.add(new SceneCluster(clusterStart, clusterEnd, count, gapBefore, durationSeconds - clusterEnd));
        return clusters;
    }

    private static SceneCluster findIntroCluster(List<SceneCluster> clusters, double durationSeconds) {
        double maxEnd = Math.min(INTRO_MAX_BOUNDARY_SECONDS, durationSeconds);
        if (maxEnd < INTRO_MIN_BOUNDARY_SECONDS) {
            return null;
        }

        double maxIntroStart = durationSeconds * 0.5;
        return clusters.stream()
                .filter(c -> c.count >= MIN_CLUSTER_CUTS)
                .filter(c -> c.start < maxIntroStart)
                .filter(c -> c.end >= INTRO_MIN_BOUNDARY_SECONDS && c.end <= maxEnd)
                .max(Comparator.comparingDouble(SceneDetector::scoreIntroCluster))
                .orElse(null);
    }

    private static SceneCluster findOutroCluster(List<SceneCluster> clusters, double durationSeconds, double introEnd) {
        double windowEnd = durationSeconds - OUTRO_END_MARGIN_SECONDS;
        double windowStart = Math.max(durationSeconds * 0.5, durationSeconds - OUTRO_WINDOW_OFFSET_SECONDS);
        if (introEnd > 0.0) {
            windowStart = Math.max(windowStart, introEnd);
        }
        if (windowStart >= windowEnd) {
            return null;
        }

        final double minOutroStart = windowStart;
        return clusters.stream()
                .filter(c -> c.count >= MIN_CLUSTER_CUTS)
                .filter(c -> c.start >= minOutroStart && c.start <= windowEnd)
                .filter(c -> introEnd < 0.0 || c.start > introEnd)
                .max(Comparator.comparingDouble(SceneDetector::scoreOutroCluster))
                .orElse(null);
    }

    private static double scoreIntroCluster(SceneCluster cluster) {
        double span = cluster.end - cluster.start;
        return cluster.count * 2.0
                + Math.min(span, 90.0) / 10.0
                + Math.min(cluster.gapAfter, 60.0) / 10.0;
    }

    private static double scoreOutroCluster(SceneCluster cluster) {
        double span = cluster.end - cluster.start;
        return cluster.count * 2.0
                + Math.min(span, 90.0) / 10.0
                + Math.min(cluster.gapBefore, 60.0) / 10.0;
    }

    private static final class SceneCluster {
        final double start;
        final double end;
        final int count;
        final double gapBefore;
        final double gapAfter;

        SceneCluster(double start, double end, int count, double gapBefore, double gapAfter) {
            this.start = start;
            this.end = end;
            this.count = count;
            this.gapBefore = gapBefore;
            this.gapAfter = gapAfter;
        }
    }
}
