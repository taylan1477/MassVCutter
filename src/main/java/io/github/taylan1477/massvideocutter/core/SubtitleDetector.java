package io.github.taylan1477.massvideocutter.core;

import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects intro (OP) and outro (ED) segments from sidecar or embedded subtitles.
 */
public class SubtitleDetector {

    private static final Logger logger = LoggerFactory.getLogger(SubtitleDetector.class);

    private static final double INTRO_SEARCH_WINDOW_SECONDS = 300.0;
    private static final double OUTRO_SEARCH_WINDOW_SECONDS = 300.0;
    private static final double MAX_MERGE_GAP_SECONDS = 15.0;
    private static final long FFMPEG_EXTRACT_TIMEOUT_SECONDS = 60;

    private static final List<String> SIDECAR_EXTENSIONS = List.of(".ass", ".ssa", ".srt");

    private static final Pattern INTRO_MARKER_PATTERN = Pattern.compile("(?i)\\b(op|opening|intro)\\b");
    private static final Pattern OUTRO_MARKER_PATTERN = Pattern.compile("(?i)\\b(ed|ending|outro)\\b");

    private static final Pattern SRT_TIME_RANGE_PATTERN = Pattern.compile(
            "^\\s*(\\d{1,3}:\\d{2}:\\d{2}[,.]\\d{1,3})\\s*-->\\s*(\\d{1,3}:\\d{2}:\\d{2}[,.]\\d{1,3})(?:\\s+.*)?$"
    );
    private static final Pattern ASS_OVERRIDE_PATTERN = Pattern.compile("\\{[^}]*}");

    public record SubtitleCue(double startSeconds, double endSeconds, String styleOrLabel, String text) {
    }

    private record TimeRange(double start, double end) {
        double duration() {
            return end - start;
        }
    }

    /**
     * Parses SubRip (.srt) subtitle content into normalized cues.
     */
    public List<SubtitleCue> parseSrt(String srtContent) {
        if (srtContent == null || srtContent.isBlank()) {
            return List.of();
        }

        String normalized = stripBom(srtContent).replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);

        List<SubtitleCue> cues = new ArrayList<>();
        int i = 0;
        while (i < lines.length) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                i++;
                continue;
            }

            Matcher timeMatcher = SRT_TIME_RANGE_PATTERN.matcher(line);
            if (!timeMatcher.matches()) {
                // Skip optional numeric cue index and retry on next line
                i++;
                continue;
            }

            double start = parseTimestamp(timeMatcher.group(1));
            double end = parseTimestamp(timeMatcher.group(2));
            i++;

            StringBuilder textBuilder = new StringBuilder();
            while (i < lines.length && !lines[i].trim().isEmpty()) {
                if (textBuilder.length() > 0) {
                    textBuilder.append('\n');
                }
                textBuilder.append(lines[i].trim());
                i++;
            }

            if (start >= 0 && end > start) {
                cues.add(new SubtitleCue(start, end, "", textBuilder.toString()));
            }
        }

        return cues;
    }

    /**
     * Parses SubStation Alpha (.ass / .ssa) subtitle content into normalized cues.
     */
    public List<SubtitleCue> parseAss(String assContent) {
        if (assContent == null || assContent.isBlank()) {
            return List.of();
        }

        String normalized = stripBom(assContent).replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);

        List<SubtitleCue> cues = new ArrayList<>();
        boolean seenSection = false;
        boolean inEvents = false;

        int startIdx = 1;
        int endIdx = 2;
        int styleIdx = 3;
        int nameIdx = 4;
        int textIdx = 9;
        int fieldCount = 10;

        for (String rawLine : lines) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || trimmed.startsWith(";")) {
                continue;
            }

            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                seenSection = true;
                inEvents = trimmed.equalsIgnoreCase("[Events]");
                if (inEvents) {
                    startIdx = 1;
                    endIdx = 2;
                    styleIdx = 3;
                    nameIdx = 4;
                    textIdx = 9;
                    fieldCount = 10;
                }
                continue;
            }

            if (seenSection && !inEvents) {
                continue;
            }

            if (regionMatchesIgnoreCase(trimmed, "Format:")) {
                String formatSpec = trimmed.substring("Format:".length());
                String[] cols = formatSpec.split(",");
                if (cols.length > 0) {
                    fieldCount = cols.length;
                    startIdx = -1;
                    endIdx = -1;
                    styleIdx = -1;
                    nameIdx = -1;
                    textIdx = -1;
                    for (int idx = 0; idx < cols.length; idx++) {
                        String col = cols[idx].trim().toLowerCase(Locale.ROOT);
                        switch (col) {
                            case "start" -> startIdx = idx;
                            case "end" -> endIdx = idx;
                            case "style" -> styleIdx = idx;
                            case "name", "actor" -> nameIdx = idx;
                            case "text" -> textIdx = idx;
                            default -> {
                                // Ignore unused ASS columns
                            }
                        }
                    }
                    if (textIdx < 0) {
                        textIdx = cols.length - 1;
                    }
                }
                continue;
            }

            if (regionMatchesIgnoreCase(trimmed, "Dialogue:")) {
                if (startIdx < 0 || endIdx < 0 || textIdx < 0 || fieldCount <= 0) {
                    continue;
                }
                String payload = trimmed.substring("Dialogue:".length()).stripLeading();
                String[] parts = payload.split(",", fieldCount);
                int requiredLen = Math.max(startIdx, Math.max(endIdx, textIdx)) + 1;
                if (parts.length < requiredLen) {
                    continue;
                }

                double start = parseTimestamp(parts[startIdx].trim());
                double end = parseTimestamp(parts[endIdx].trim());
                if (start < 0 || end <= start) {
                    continue;
                }

                String style = (styleIdx >= 0 && styleIdx < parts.length) ? parts[styleIdx].trim() : "";
                String name = (nameIdx >= 0 && nameIdx < parts.length) ? parts[nameIdx].trim() : "";
                String styleOrLabel = !style.isEmpty() ? style : name;

                String text = cleanAssText(parts[textIdx]);
                cues.add(new SubtitleCue(start, end, styleOrLabel, text));
            }
        }

        return cues;
    }

    /**
     * Detects intro (first 5 minutes) and outro (last 5 minutes) ranges from parsed subtitle cues.
     */
    public Optional<VolumeAnalyzer.IntroOutroResult> detectFromCues(List<SubtitleCue> cues, double videoDuration) {
        if (cues == null || cues.isEmpty() || videoDuration <= 0) {
            return Optional.empty();
        }

        double introLimit = Math.min(INTRO_SEARCH_WINDOW_SECONDS, videoDuration);
        double outroStartFloor = Math.max(0.0, videoDuration - OUTRO_SEARCH_WINDOW_SECONDS);

        List<SubtitleCue> introCues = new ArrayList<>();
        List<SubtitleCue> outroCues = new ArrayList<>();

        for (SubtitleCue cue : cues) {
            if (cue == null || cue.endSeconds() <= cue.startSeconds() || cue.startSeconds() < 0) {
                continue;
            }
            if (cue.startSeconds() <= introLimit && matchesMarker(INTRO_MARKER_PATTERN, cue)) {
                introCues.add(cue);
            }
            if (cue.endSeconds() >= outroStartFloor && cue.startSeconds() < videoDuration
                    && matchesMarker(OUTRO_MARKER_PATTERN, cue)) {
                outroCues.add(cue);
            }
        }

        TimeRange intro = mergeAndSelectLongest(introCues, videoDuration);
        TimeRange outro = mergeAndSelectLongest(outroCues, videoDuration);

        if (intro != null && outro != null && outro.start() <= intro.end()) {
            logger.debug("Detected outro ({}s) overlaps intro ({}s); ignoring outro",
                    outro.start(), intro.end());
            outro = null;
        }

        if (intro == null && outro == null) {
            return Optional.empty();
        }

        double introStart = intro != null ? intro.start() : -1.0;
        double introEnd = intro != null ? intro.end() : -1.0;
        double outroStart = outro != null ? outro.start() : -1.0;
        double outroEnd = outro != null ? outro.end() : -1.0;

        double trimStart = intro != null ? introEnd : 0.0;
        double trimEnd = outro != null ? outroStart : videoDuration;

        if (trimEnd <= trimStart) {
            return Optional.empty();
        }

        return Optional.of(new VolumeAnalyzer.IntroOutroResult(
                introStart, introEnd, outroStart, outroEnd,
                trimStart, trimEnd, videoDuration
        ));
    }

    /**
     * Finds a sibling sidecar subtitle (.ass, .ssa, .srt) sharing the video's filename stem.
     */
    public Optional<File> findSidecarSubtitle(File videoFile) {
        if (videoFile == null) {
            return Optional.empty();
        }

        File parentDir = videoFile.getParentFile();
        if (parentDir == null) {
            parentDir = new File(".");
        }
        if (!parentDir.isDirectory()) {
            return Optional.empty();
        }

        String fileName = videoFile.getName();
        int dotIndex = fileName.lastIndexOf('.');
        String stem = dotIndex > 0 ? fileName.substring(0, dotIndex) : fileName;
        if (stem.isBlank()) {
            return Optional.empty();
        }

        for (String ext : SIDECAR_EXTENSIONS) {
            File candidate = new File(parentDir, stem + ext);
            if (candidate.isFile()) {
                return Optional.of(candidate);
            }
        }

        File[] siblings = parentDir.listFiles();
        if (siblings != null) {
            for (String ext : SIDECAR_EXTENSIONS) {
                String targetName = stem + ext;
                for (File sibling : siblings) {
                    if (sibling.isFile() && sibling.getName().equalsIgnoreCase(targetName)) {
                        return Optional.of(sibling);
                    }
                }
            }
        }

        return Optional.empty();
    }

    /**
     * Detects intro/outro using a sidecar subtitle if present, otherwise extracts embedded subtitles via FFmpeg.
     */
    public Optional<VolumeAnalyzer.IntroOutroResult> detectIntroOutro(File videoFile, double videoDuration) {
        if (videoFile == null || videoDuration <= 0) {
            return Optional.empty();
        }

        Optional<File> sidecar = findSidecarSubtitle(videoFile);
        if (sidecar.isPresent()) {
            File subtitleFile = sidecar.get();
            try {
                String content = Files.readString(subtitleFile.toPath(), StandardCharsets.UTF_8);
                List<SubtitleCue> cues = parseByFilename(subtitleFile.getName(), content);
                return detectFromCues(cues, videoDuration);
            } catch (IOException e) {
                logger.warn("Failed to read sidecar subtitle: {}", subtitleFile.getAbsolutePath(), e);
                return Optional.empty();
            }
        }

        if (!videoFile.isFile()) {
            return Optional.empty();
        }

        String extractedSrt = extractEmbeddedSubtitlesAsSrt(videoFile);
        if (extractedSrt == null || extractedSrt.isBlank()) {
            return Optional.empty();
        }

        return detectFromCues(parseSrt(extractedSrt), videoDuration);
    }

    protected String extractEmbeddedSubtitlesAsSrt(File videoFile) {
        List<String> command = List.of(
                FFmpegWrapper.getExecutablePath(),
                "-y",
                "-protocol_whitelist", "file,pipe",
                "-i", videoFile.getAbsolutePath(),
                "-map", "0:s:0",
                "-f", "srt",
                "-"
        );

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(false);

        Process process = null;
        try {
            process = pb.start();
            ByteArrayOutputStream stderrBuffer = new ByteArrayOutputStream();
            InputStream stderrStream = process.getErrorStream();
            Thread stderrDrainer = new Thread(() -> drainStream(stderrStream, stderrBuffer), "ffmpeg-sub-stderr");
            stderrDrainer.setDaemon(true);
            stderrDrainer.start();

            byte[] stdoutBytes;
            try (InputStream stdoutStream = process.getInputStream()) {
                stdoutBytes = stdoutStream.readAllBytes();
            }

            boolean finished = process.waitFor(FFMPEG_EXTRACT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            stderrDrainer.join(2000);

            if (!finished) {
                logger.warn("FFmpeg subtitle extraction timed out for: {}", videoFile.getName());
                process.destroyForcibly();
                return null;
            }

            if (process.exitValue() != 0) {
                logger.debug("FFmpeg subtitle extraction returned exit code {} for {}: {}",
                        process.exitValue(), videoFile.getName(),
                        stderrBuffer.toString(StandardCharsets.UTF_8));
                return null;
            }

            return new String(stdoutBytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            logger.debug("Could not run FFmpeg for embedded subtitle extraction: {}", e.getMessage());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return null;
        }
    }

    private List<SubtitleCue> parseByFilename(String fileName, String content) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ass") || lower.endsWith(".ssa")) {
            return parseAss(content);
        }
        return parseSrt(content);
    }

    private TimeRange mergeAndSelectLongest(List<SubtitleCue> cues, double videoDuration) {
        if (cues.isEmpty()) {
            return null;
        }

        List<SubtitleCue> sorted = new ArrayList<>(cues);
        sorted.sort(Comparator.comparingDouble(SubtitleCue::startSeconds)
                .thenComparingDouble(SubtitleCue::endSeconds));

        List<TimeRange> merged = new ArrayList<>();
        double currentStart = clamp(sorted.get(0).startSeconds(), 0.0, videoDuration);
        double currentEnd = clamp(sorted.get(0).endSeconds(), 0.0, videoDuration);

        for (int i = 1; i < sorted.size(); i++) {
            SubtitleCue next = sorted.get(i);
            double nextStart = clamp(next.startSeconds(), 0.0, videoDuration);
            double nextEnd = clamp(next.endSeconds(), 0.0, videoDuration);

            if (nextStart <= currentEnd + MAX_MERGE_GAP_SECONDS) {
                currentEnd = Math.max(currentEnd, nextEnd);
            } else {
                if (currentEnd > currentStart) {
                    merged.add(new TimeRange(currentStart, currentEnd));
                }
                currentStart = nextStart;
                currentEnd = nextEnd;
            }
        }
        if (currentEnd > currentStart) {
            merged.add(new TimeRange(currentStart, currentEnd));
        }

        return merged.stream()
                .max(Comparator.comparingDouble(TimeRange::duration))
                .orElse(null);
    }

    private static boolean matchesMarker(Pattern pattern, SubtitleCue cue) {
        if (cue.styleOrLabel() != null && !cue.styleOrLabel().isEmpty()
                && pattern.matcher(cue.styleOrLabel()).find()) {
            return true;
        }
        return cue.text() != null && !cue.text().isEmpty()
                && pattern.matcher(cue.text()).find();
    }

    private static double parseTimestamp(String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            return -1.0;
        }
        String normalized = timestamp.trim().replace(',', '.');
        String[] hms = normalized.split(":");
        if (hms.length != 3) {
            return -1.0;
        }
        try {
            int hours = Integer.parseInt(hms[0]);
            int minutes = Integer.parseInt(hms[1]);
            double seconds = Double.parseDouble(hms[2]);
            if (hours < 0 || minutes < 0 || minutes >= 60 || seconds < 0 || seconds >= 60) {
                return -1.0;
            }
            return hours * 3600.0 + minutes * 60.0 + seconds;
        } catch (NumberFormatException e) {
            return -1.0;
        }
    }

    private static String cleanAssText(String rawText) {
        String withoutOverrides = ASS_OVERRIDE_PATTERN.matcher(rawText).replaceAll("");
        return withoutOverrides
                .replace("\\N", " ")
                .replace("\\n", " ")
                .replace("\\h", " ")
                .trim();
    }

    private static String stripBom(String content) {
        return (!content.isEmpty() && content.charAt(0) == '\uFEFF')
                ? content.substring(1)
                : content;
    }

    private static boolean regionMatchesIgnoreCase(String text, String prefix) {
        return text.length() >= prefix.length()
                && text.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static void drainStream(InputStream stream, ByteArrayOutputStream out) {
        byte[] buffer = new byte[1024];
        try (stream) {
            int read;
            while ((read = stream.read(buffer)) != -1) {
                if (out.size() < 4096) {
                    out.write(buffer, 0, read);
                }
            }
        } catch (IOException ignored) {
            // Stream closed on process termination
        }
    }
}
