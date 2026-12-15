package io.github.taylan1477.massvideocutter.core.ffmpeg;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

/**
 * Probes stream codec profiles and local GOP keyframe positions using {@code ffprobe}
 * so Smart Cut can match source encoding parameters at non-keyframe cut boundaries.
 */
public class KeyframeProber {

    private static final Logger logger = LoggerFactory.getLogger(KeyframeProber.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long FFPROBE_TIMEOUT_SECONDS = 15;
    private static final double KEYFRAME_PRE_PADDING_SEC = 2.0;

    public record StreamProfile(
            String videoCodec,
            String videoProfile,
            String pixFmt,
            String frameRate,
            int videoTimescale,
            boolean hasAudio,
            String audioCodec,
            int audioSampleRate,
            int audioChannels,
            boolean hasSubtitles
    ) {}

    private final String explicitFfprobePath;

    public KeyframeProber() {
        this(null);
    }

    public KeyframeProber(String ffprobePath) {
        this.explicitFfprobePath = (ffprobePath != null && !ffprobePath.isBlank()) ? ffprobePath.trim() : null;
    }

    private String resolveFfprobePath() {
        return explicitFfprobePath != null ? explicitFfprobePath : FFmpegWrapper.getFfprobePath();
    }

    /**
     * Probes the primary video, audio, and subtitle stream parameters of a media file.
     */
    public Optional<StreamProfile> probeStreamProfile(String inputPath) {
        if (inputPath == null || inputPath.isBlank()) {
            return Optional.empty();
        }
        List<String> cmd = List.of(
                resolveFfprobePath(),
                "-v", "error",
                "-protocol_whitelist", "file,pipe",
                "-show_streams",
                "-of", "json",
                inputPath
        );
        Optional<String> stdout = runProbeCommand(cmd);
        return stdout.flatMap(KeyframeProber::parseStreamProfileJson);
    }

    /**
     * Parses {@code ffprobe -show_streams -of json} output into a {@link StreamProfile}.
     */
    public static Optional<StreamProfile> parseStreamProfileJson(String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = MAPPER.readTree(json);
            JsonNode streams = root.path("streams");
            if (!streams.isArray() || streams.isEmpty()) {
                return Optional.empty();
            }

            JsonNode primaryVideo = null;
            JsonNode primaryAudio = null;
            boolean hasSubtitles = false;

            for (JsonNode stream : streams) {
                String type = stream.path("codec_type").asText("");
                if ("video".equalsIgnoreCase(type)) {
                    int attachedPic = stream.path("disposition").path("attached_pic").asInt(0);
                    if (attachedPic == 1) {
                        continue;
                    }
                    if (primaryVideo == null) {
                        primaryVideo = stream;
                    }
                } else if ("audio".equalsIgnoreCase(type)) {
                    if (primaryAudio == null) {
                        primaryAudio = stream;
                    }
                } else if ("subtitle".equalsIgnoreCase(type)) {
                    hasSubtitles = true;
                }
            }

            if (primaryVideo == null) {
                return Optional.empty();
            }

            String videoCodec = textOrEmpty(primaryVideo, "codec_name").toLowerCase(Locale.ROOT);
            if (videoCodec.isEmpty()) {
                return Optional.empty();
            }
            String videoProfile = textOrEmpty(primaryVideo, "profile");
            String pixFmt = textOrEmpty(primaryVideo, "pix_fmt");
            String frameRate = textOrEmpty(primaryVideo, "r_frame_rate");
            if (frameRate.isEmpty() || "0/0".equals(frameRate)) {
                frameRate = textOrEmpty(primaryVideo, "avg_frame_rate");
            }
            if ("0/0".equals(frameRate)) {
                frameRate = "";
            }
            int videoTimescale = parseTimescale(textOrEmpty(primaryVideo, "time_base"));

            boolean hasAudio = primaryAudio != null;
            String audioCodec = hasAudio ? textOrEmpty(primaryAudio, "codec_name").toLowerCase(Locale.ROOT) : "";
            int audioSampleRate = hasAudio ? parseIntOrDefault(textOrEmpty(primaryAudio, "sample_rate"), 0) : 0;
            int audioChannels = hasAudio ? primaryAudio.path("channels").asInt(0) : 0;

            return Optional.of(new StreamProfile(
                    videoCodec,
                    videoProfile,
                    pixFmt,
                    frameRate,
                    videoTimescale,
                    hasAudio,
                    audioCodec,
                    audioSampleRate,
                    audioChannels,
                    hasSubtitles
            ));
        } catch (Exception e) {
            logger.warn("Failed to parse ffprobe stream profile JSON: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Parses an FFmpeg {@code time_base} string such as {@code "1/1000"} or {@code "1/90000"}
     * into its integer denominator timescale, or {@code 0} if unavailable.
     */
    public static int parseTimescale(String timeBase) {
        if (timeBase == null || timeBase.isBlank()) {
            return 0;
        }
        String trimmed = timeBase.trim();
        int slashIdx = trimmed.indexOf('/');
        if (slashIdx <= 0 || slashIdx >= trimmed.length() - 1) {
            return 0;
        }
        try {
            int num = Integer.parseInt(trimmed.substring(0, slashIdx).trim());
            int den = Integer.parseInt(trimmed.substring(slashIdx + 1).trim());
            if (num <= 0 || den <= 0) {
                return 0;
            }
            return (num == 1) ? den : (den / num);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Finds video keyframes in a local window starting shortly before {@code targetSec}.
     */
    public List<Double> findKeyframesNear(String inputPath, double targetSec, double windowSec) {
        if (inputPath == null || inputPath.isBlank() || windowSec <= 0.0) {
            return Collections.emptyList();
        }
        double probeStart = Math.max(0.0, targetSec - KEYFRAME_PRE_PADDING_SEC);
        double probeDuration = windowSec + KEYFRAME_PRE_PADDING_SEC;
        String interval = String.format(Locale.US, "%.3f%%+%.3f", probeStart, probeDuration);

        List<String> cmd = List.of(
                resolveFfprobePath(),
                "-v", "error",
                "-protocol_whitelist", "file,pipe",
                "-select_streams", "v:0",
                "-show_entries", "packet=pts_time,dts_time,flags",
                "-read_intervals", interval,
                "-of", "csv=p=0",
                inputPath
        );
        Optional<String> stdout = runProbeCommand(cmd);
        return stdout.map(KeyframeProber::parseKeyframeCsv).orElse(Collections.emptyList());
    }

    /**
     * Parses {@code ffprobe -show_entries packet=pts_time,dts_time,flags -of csv=p=0} rows,
     * returning sorted unique non-negative timestamps for keyframe packets ({@code K} flag).
     */
    public static List<Double> parseKeyframeCsv(String csvOutput) {
        if (csvOutput == null || csvOutput.isBlank()) {
            return Collections.emptyList();
        }
        Set<Double> sorted = new TreeSet<>();
        String[] lines = csvOutput.split("\\R");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split(",", -1);
            if (parts.length < 3 || !parts[2].contains("K")) {
                continue;
            }
            double ts = parseTimestampField(parts[0]);
            if (!Double.isFinite(ts)) {
                ts = parseTimestampField(parts[1]);
            }
            if (Double.isFinite(ts) && ts >= 0.0) {
                sorted.add(ts);
            }
        }
        return new ArrayList<>(sorted);
    }

    protected Optional<String> runProbeCommand(List<String> command) {
        Process process = null;
        try {
            process = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            StringBuilder stdout = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    stdout.append(line).append('\n');
                }
            }
            boolean finished = process.waitFor(FFPROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                logger.warn("ffprobe timed out for command: {}", command);
                process.destroyForcibly();
                return Optional.empty();
            }
            if (process.exitValue() != 0) {
                logger.debug("ffprobe exited with status {} for command: {}", process.exitValue(), command);
                return Optional.empty();
            }
            return Optional.of(stdout.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return Optional.empty();
        } catch (IOException e) {
            logger.debug("Failed to run ffprobe: {}", e.getMessage());
            if (process != null) {
                process.destroyForcibly();
            }
            return Optional.empty();
        }
    }

    private static double parseTimestampField(String raw) {
        if (raw == null) {
            return Double.NaN;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "N/A".equalsIgnoreCase(trimmed)) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(trimmed);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static String textOrEmpty(JsonNode node, String field) {
        JsonNode val = node.path(field);
        if (val.isMissingNode() || val.isNull()) {
            return "";
        }
        String s = val.asText("").trim();
        return "unknown".equalsIgnoreCase(s) ? "" : s;
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
