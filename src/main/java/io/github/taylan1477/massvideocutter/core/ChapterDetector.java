package io.github.taylan1477.massvideocutter.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Detects intro and outro boundaries from embedded container chapters (MKV/MP4) via ffprobe.
 */
public class ChapterDetector {

    private static final Logger logger = LoggerFactory.getLogger(ChapterDetector.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final long PROBE_TIMEOUT_SECONDS = 10;

    private static final double INTRO_MAX_POSITION_RATIO = 0.45;
    private static final double MIN_INTRO_DURATION_SECONDS = 15.0;
    private static final double MAX_INTRO_DURATION_SECONDS = 210.0;

    private static final double OUTRO_MIN_POSITION_RATIO = 0.55;
    private static final double MIN_OUTRO_DURATION_SECONDS = 10.0;
    private static final double MAX_OUTRO_DURATION_SECONDS = 240.0;

    private static final Pattern INTRO_TITLE_PATTERN = Pattern.compile(
            "(?i)^(op(\\s*\\d+)?|opening|intro|theme\\s*song|title\\s*sequence|a\\u00e7\\u0131l\\u0131\\u015f|acilis)(\\b|[\\s:\\-\\u2013\\u2014].*)");

    private static final Pattern OUTRO_TITLE_PATTERN = Pattern.compile(
            "(?i)^(ed(\\s*\\d+)?|ending|outro|end\\s*credits|credits|preview|next\\s*episode(\\s*preview)?|kapan\\u0131\\u015f|kapanis)(\\b|[\\s:\\-\\u2013\\u2014].*)");

    public record ChapterEntry(String title, double startSeconds, double endSeconds) {}

    private final String explicitFfprobePath;

    public ChapterDetector() {
        this(null);
    }

    public ChapterDetector(String ffprobePath) {
        this.explicitFfprobePath = (ffprobePath != null && !ffprobePath.isBlank()) ? ffprobePath.trim() : null;
    }

    private String resolveFfprobePath() {
        return explicitFfprobePath != null ? explicitFfprobePath : FFmpegWrapper.getFfprobePath();
    }

    public static List<String> buildProbeChaptersCommand(String ffprobePath, String videoPath) {
        return List.of(
                ffprobePath,
                "-v", "error",
                "-protocol_whitelist", "file,pipe",
                "-show_chapters",
                "-show_entries", "format=duration",
                "-of", "json",
                videoPath
        );
    }

    public Optional<VolumeAnalyzer.IntroOutroResult> detectIntroOutro(File videoFile, double fallbackDuration) {
        if (videoFile == null || !videoFile.isFile()) {
            return Optional.empty();
        }

        try {
            ProcessBuilder pb = new ProcessBuilder(
                    buildProbeChaptersCommand(resolveFfprobePath(), videoFile.getAbsolutePath()));
            pb.redirectErrorStream(false);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);

            Process process = pb.start();
            StringBuilder stdout = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    stdout.append(line).append('\n');
                }
            }

            boolean finished = process.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                logger.warn("ffprobe chapter probe timed out for {}", videoFile.getName());
                return Optional.empty();
            }

            if (process.exitValue() != 0) {
                logger.debug("ffprobe chapter probe exited with {} for {}", process.exitValue(), videoFile.getName());
                return Optional.empty();
            }

            return parseChaptersJson(stdout.toString(), fallbackDuration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            logger.warn("Chapter probe failed for {}: {}", videoFile.getName(), e.getMessage());
            return Optional.empty();
        }
    }

    public Optional<VolumeAnalyzer.IntroOutroResult> parseChaptersJson(String json, double fallbackDuration) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }

        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            if (root == null || !root.isObject()) {
                return Optional.empty();
            }

            double totalDuration = fallbackDuration > 0 ? fallbackDuration : 0.0;
            JsonNode formatDurationNode = root.path("format").path("duration");
            if (!formatDurationNode.isMissingNode() && !formatDurationNode.isNull()) {
                double parsedDuration = parsePositiveDouble(formatDurationNode.asText(""));
                if (parsedDuration > 0) {
                    totalDuration = parsedDuration;
                }
            }

            JsonNode chaptersNode = root.path("chapters");
            if (!chaptersNode.isArray() || chaptersNode.isEmpty()) {
                return Optional.empty();
            }

            List<ChapterEntry> chapters = new ArrayList<>();
            double maxEnd = 0.0;
            for (JsonNode ch : chaptersNode) {
                double start = parseNonNegativeDouble(ch.path("start_time").asText(""));
                double end = parseNonNegativeDouble(ch.path("end_time").asText(""));
                if (Double.isNaN(start) || Double.isNaN(end) || end <= start) {
                    continue;
                }
                String title = ch.path("tags").path("title").asText("").trim();
                chapters.add(new ChapterEntry(title, start, end));
                if (end > maxEnd) {
                    maxEnd = end;
                }
            }

            if (chapters.isEmpty()) {
                return Optional.empty();
            }
            if (totalDuration <= 0) {
                totalDuration = maxEnd;
            }
            if (totalDuration <= 0) {
                return Optional.empty();
            }

            ChapterEntry intro = null;
            double outroStart = Double.MAX_VALUE;
            double outroEnd = 0.0;
            boolean hasOutro = false;

            for (ChapterEntry ch : chapters) {
                if (ch.title().isBlank()) {
                    continue;
                }
                double chDuration = ch.endSeconds() - ch.startSeconds();

                if (intro == null
                        && ch.startSeconds() <= totalDuration * INTRO_MAX_POSITION_RATIO
                        && chDuration >= MIN_INTRO_DURATION_SECONDS
                        && chDuration <= MAX_INTRO_DURATION_SECONDS
                        && INTRO_TITLE_PATTERN.matcher(ch.title()).matches()) {
                    intro = ch;
                    continue;
                }

                if (ch.startSeconds() >= totalDuration * OUTRO_MIN_POSITION_RATIO
                        && chDuration >= MIN_OUTRO_DURATION_SECONDS
                        && chDuration <= MAX_OUTRO_DURATION_SECONDS
                        && OUTRO_TITLE_PATTERN.matcher(ch.title()).matches()) {
                    hasOutro = true;
                    outroStart = Math.min(outroStart, ch.startSeconds());
                    outroEnd = Math.max(outroEnd, ch.endSeconds());
                }
            }

            if (intro == null && !hasOutro) {
                return Optional.empty();
            }

            double introStart = intro != null ? intro.startSeconds() : 0.0;
            double introEnd = intro != null ? intro.endSeconds() : 0.0;
            double trimStart = intro != null ? intro.endSeconds() : 0.0;
            double trimEnd = hasOutro ? outroStart : totalDuration;

            if (trimEnd <= trimStart) {
                return Optional.empty();
            }

            return Optional.of(new VolumeAnalyzer.IntroOutroResult(
                    introStart,
                    introEnd,
                    hasOutro ? outroStart : 0.0,
                    hasOutro ? outroEnd : 0.0,
                    trimStart,
                    trimEnd,
                    totalDuration
            ));
        } catch (Exception e) {
            logger.debug("Failed to parse ffprobe chapters JSON: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private static double parsePositiveDouble(String raw) {
        if (raw == null || raw.isBlank()) {
            return -1.0;
        }
        try {
            double val = Double.parseDouble(raw.trim());
            return Double.isFinite(val) && val > 0 ? val : -1.0;
        } catch (NumberFormatException e) {
            return -1.0;
        }
    }

    private static double parseNonNegativeDouble(String raw) {
        if (raw == null || raw.isBlank()) {
            return Double.NaN;
        }
        try {
            double val = Double.parseDouble(raw.trim());
            return Double.isFinite(val) && val >= 0 ? val : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
