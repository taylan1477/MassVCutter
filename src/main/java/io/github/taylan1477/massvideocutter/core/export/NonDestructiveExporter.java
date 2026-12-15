package io.github.taylan1477.massvideocutter.core.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.github.taylan1477.massvideocutter.core.SegmentCalculator;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.SkipSegment;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Generates non-destructive sidecar files ({@code .edl} for mpv/Kodi, Jellyfin Intro Skipper JSON,
 * and Matroska Chapter XML / FFmetadata) so media servers and players can skip OP/ED segments
 * without duplicating or re-encoding video files.
 */
public final class NonDestructiveExporter {

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final Pattern MPV_SAFE_TOKEN = Pattern.compile("^[A-Za-z0-9._-]+$");
    private static final double MIN_CHAPTER_SPAN_SEC = 0.25;

    public enum ExportFormat {
        MPV_EDL("mpv EDL (.edl)", ".edl"),
        KODI_EDL("Kodi / MPlayer EDL (.edl)", ".edl"),
        JELLYFIN_JSON("Jellyfin Intro Skipper JSON (.segments.json)", ".segments.json"),
        MKV_CHAPTER_XML("MKV Chapter XML (.chapters.xml)", ".chapters.xml");

        private final String label;
        private final String extension;

        ExportFormat(String label, String extension) {
            this.label = label;
            this.extension = extension;
        }

        public String label() {
            return label;
        }

        public String extension() {
            return extension;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public record ChapterInterval(double startSec, double endSec, String title) {}

    private record JellyfinSegment(String type, double startSeconds, double endSeconds, String label) {}

    private record JellyfinEpisodePayload(String episodeFile, double durationSeconds, List<JellyfinSegment> segments) {}

    private NonDestructiveExporter() {}

    /**
     * Formats kept playback slices in {@code mpv EDL v0} specification.
     * Special characters and multibyte UTF-8 filenames are encoded via {@code %<byteLength>%<name>}.
     */
    public static String formatMpvEdl(String videoFileName, double totalDuration, List<SkipSegment> skipSegments) {
        String safeName = (videoFileName == null || videoFileName.isBlank()) ? "video.mkv" : videoFileName;
        String encodedName = encodeMpvField(safeName);
        StringBuilder sb = new StringBuilder("# mpv EDL v0\n");
        List<SegmentCalculator.TimeRange> kept = SegmentCalculator.computeKeptRanges(totalDuration, skipSegments);
        for (SegmentCalculator.TimeRange slice : kept) {
            if (slice.duration() > 0.0) {
                sb.append(String.format(Locale.US, "%s,%.3f,%.3f\n", encodedName, slice.start(), slice.duration()));
            }
        }
        return sb.toString();
    }

    /**
     * Escapes a filename field per the {@code mpv} EDL v0 length-prefix syntax using UTF-8 byte counts.
     */
    public static String encodeMpvField(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (MPV_SAFE_TOKEN.matcher(value).matches()) {
            return value;
        }
        int utf8Bytes = value.getBytes(StandardCharsets.UTF_8).length;
        return "%" + utf8Bytes + "%" + value;
    }

    /**
     * Formats skipped regions as tab-separated 3-column Kodi/MPlayer EDL commercial-skip records ({@code action=3}).
     */
    public static String formatKodiEdl(double totalDuration, List<SkipSegment> skipSegments) {
        StringBuilder sb = new StringBuilder();
        for (SkipSegment seg : sanitizeSegments(totalDuration, skipSegments)) {
            sb.append(String.format(Locale.US, "%.3f\t%.3f\t3\n", seg.start(), seg.end()));
        }
        return sb.toString();
    }

    /**
     * Formats skipped segments as a Jellyfin Intro Skipper compatible JSON document.
     */
    public static String formatJellyfinJson(String videoFileName, double totalDuration, List<SkipSegment> skipSegments) {
        String fileName = (videoFileName == null || videoFileName.isBlank()) ? "video.mkv" : videoFileName;
        double safeDuration = (Double.isFinite(totalDuration) && totalDuration > 0.0) ? round3(totalDuration) : 0.0;
        List<JellyfinSegment> entries = new ArrayList<>();
        for (SkipSegment seg : sanitizeSegments(totalDuration, skipSegments)) {
            String type = toJellyfinType(seg.type());
            entries.add(new JellyfinSegment(type, round3(seg.start()), round3(seg.end()), toChapterTitle(seg.type())));
        }
        JellyfinEpisodePayload payload = new JellyfinEpisodePayload(fileName, safeDuration, entries);
        try {
            return JSON_MAPPER.writeValueAsString(payload) + "\n";
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize Jellyfin JSON", e);
        }
    }

    /**
     * Formats kept + skipped timeline spans as a Matroska XML Chapter file ({@code <Chapters>}).
     */
    public static String formatMkvChaptersXml(double totalDuration, List<SkipSegment> skipSegments) {
        List<ChapterInterval> chapters = buildChapterTimeline(totalDuration, skipSegments);
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<!-- Generated by MassVideoCutter -->\n");
        sb.append("<Chapters>\n");
        sb.append("  <EditionEntry>\n");
        sb.append("    <EditionFlagDefault>1</EditionFlagDefault>\n");
        for (ChapterInterval ch : chapters) {
            sb.append("    <ChapterAtom>\n");
            sb.append("      <ChapterTimeStart>").append(formatMatroskaTimestamp(ch.startSec())).append("</ChapterTimeStart>\n");
            sb.append("      <ChapterTimeEnd>").append(formatMatroskaTimestamp(ch.endSec())).append("</ChapterTimeEnd>\n");
            sb.append("      <ChapterDisplay>\n");
            sb.append("        <ChapterString>").append(escapeXml(ch.title())).append("</ChapterString>\n");
            sb.append("        <ChapterLanguage>eng</ChapterLanguage>\n");
            sb.append("      </ChapterDisplay>\n");
            sb.append("    </ChapterAtom>\n");
        }
        sb.append("  </EditionEntry>\n");
        sb.append("</Chapters>\n");
        return sb.toString();
    }

    /**
     * Formats chronological chapter metadata in FFmpeg {@code FFMETADATA1} syntax.
     */
    public static String formatFfmetadataChapters(double totalDuration, List<SkipSegment> skipSegments) {
        List<ChapterInterval> chapters = buildChapterTimeline(totalDuration, skipSegments);
        StringBuilder sb = new StringBuilder(";FFMETADATA1\n");
        for (ChapterInterval ch : chapters) {
            long startMs = Math.max(0L, Math.round(ch.startSec() * 1000.0));
            long endMs = Math.max(startMs + 1L, Math.round(ch.endSec() * 1000.0));
            sb.append("\n[CHAPTER]\n");
            sb.append("TIMEBASE=1/1000\n");
            sb.append("START=").append(startMs).append('\n');
            sb.append("END=").append(endMs).append('\n');
            sb.append("title=").append(escapeFfmetadataValue(ch.title())).append('\n');
        }
        return sb.toString();
    }

    /**
     * Builds a lossless FFmpeg remux command injecting an FFmetadata chapter file into an MKV container.
     */
    public static List<String> buildMkvChapterInjectCommand(
            String ffmpegPath,
            String inputMkvPath,
            String ffmetadataPath,
            String outputMkvPath) {
        return List.of(
                ffmpegPath,
                "-y",
                "-v", "error",
                "-i", inputMkvPath,
                "-i", ffmetadataPath,
                "-map", "0",
                "-map_metadata", "1",
                "-c", "copy",
                outputMkvPath
        );
    }

    /**
     * Builds a chronological, non-overlapping chapter partition of {@code [0, totalDuration]}
     * covering both kept gaps (Cold Open / Episode / Post-Credits) and skipped segments (OP / ED).
     */
    public static List<ChapterInterval> buildChapterTimeline(double totalDuration, List<SkipSegment> skipSegments) {
        if (!Double.isFinite(totalDuration) || totalDuration <= 0.0) {
            return List.of();
        }
        List<SkipSegment> sanitized = sanitizeSegments(totalDuration, skipSegments);
        if (sanitized.isEmpty()) {
            return List.of(new ChapterInterval(0.0, totalDuration, "Episode"));
        }

        List<ChapterInterval> chapters = new ArrayList<>();
        double cursor = 0.0;
        int mainPartIndex = 1;
        for (int i = 0; i < sanitized.size(); i++) {
            SkipSegment seg = sanitized.get(i);
            if (seg.start() - cursor >= MIN_CHAPTER_SPAN_SEC) {
                String keptTitle = (cursor <= MIN_CHAPTER_SPAN_SEC && seg.type() == SkipSegment.SegmentType.OP)
                        ? "Cold Open"
                        : (mainPartIndex == 1 ? "Episode" : "Episode Part " + mainPartIndex);
                if (!"Cold Open".equals(keptTitle)) {
                    mainPartIndex++;
                }
                chapters.add(new ChapterInterval(cursor, seg.start(), keptTitle));
            }
            double skipStart = Math.max(cursor, seg.start());
            if (seg.end() - skipStart >= MIN_CHAPTER_SPAN_SEC) {
                chapters.add(new ChapterInterval(skipStart, seg.end(), toChapterTitle(seg.type())));
            }
            cursor = Math.max(cursor, seg.end());
        }

        if (totalDuration - cursor >= MIN_CHAPTER_SPAN_SEC) {
            SkipSegment last = sanitized.get(sanitized.size() - 1);
            String tailTitle = (last.type() == SkipSegment.SegmentType.ED)
                    ? "Post-Credits"
                    : (mainPartIndex == 1 ? "Episode" : "Episode Part " + mainPartIndex);
            chapters.add(new ChapterInterval(cursor, totalDuration, tailTitle));
        }

        return List.copyOf(chapters);
    }

    /**
     * Resolves skip intervals for a loaded video file from multi-segment store first,
     * falling back to detected IntroOutro bounds or manual timeline markers.
     */
    public static List<SkipSegment> resolveSkipSegments(
            File file,
            TrimStateStore stateStore,
            double fallbackStart,
            double fallbackEnd,
            double fallbackDuration) {
        if (stateStore != null && file != null) {
            List<SkipSegment> explicit = stateStore.getSkipSegments(file);
            if (explicit != null && !explicit.isEmpty()) {
                return explicit;
            }
            VolumeAnalyzer.IntroOutroResult stored = stateStore.get(file);
            if (stored != null) {
                List<SkipSegment> derived = SegmentCalculator.fromIntroOutro(stored);
                if (!derived.isEmpty()) {
                    return derived;
                }
            }
        }

        if (!Double.isFinite(fallbackDuration) || fallbackDuration <= 0.0) {
            return List.of();
        }
        List<SkipSegment> manual = new ArrayList<>();
        double safeStart = Double.isFinite(fallbackStart) ? Math.max(0.0, Math.min(fallbackDuration, fallbackStart)) : 0.0;
        double safeEnd = Double.isFinite(fallbackEnd) ? Math.max(0.0, Math.min(fallbackDuration, fallbackEnd)) : 0.0;
        if (safeStart > MIN_CHAPTER_SPAN_SEC) {
            manual.add(new SkipSegment(0.0, safeStart, SkipSegment.SegmentType.OP));
        }
        if (safeEnd > safeStart && (fallbackDuration - safeEnd) > MIN_CHAPTER_SPAN_SEC) {
            manual.add(new SkipSegment(safeEnd, fallbackDuration, SkipSegment.SegmentType.ED));
        }
        return List.copyOf(manual);
    }

    public static String formatContent(
            String videoFileName,
            double totalDuration,
            List<SkipSegment> skipSegments,
            ExportFormat format) {
        ExportFormat effective = format != null ? format : ExportFormat.MPV_EDL;
        return switch (effective) {
            case MPV_EDL -> formatMpvEdl(videoFileName, totalDuration, skipSegments);
            case KODI_EDL -> formatKodiEdl(totalDuration, skipSegments);
            case JELLYFIN_JSON -> formatJellyfinJson(videoFileName, totalDuration, skipSegments);
            case MKV_CHAPTER_XML -> formatMkvChaptersXml(totalDuration, skipSegments);
        };
    }

    /**
     * Resolves the sidecar output path by stripping the video extension and appending the format suffix.
     */
    public static Path resolveOutputPath(File videoFile, ExportFormat format, Path outputDirOverride) {
        if (videoFile == null) {
            throw new IllegalArgumentException("videoFile cannot be null");
        }
        ExportFormat effective = format != null ? format : ExportFormat.MPV_EDL;
        String fileName = videoFile.getName();
        int dotIdx = fileName.lastIndexOf('.');
        String stem = dotIdx > 0 ? fileName.substring(0, dotIdx) : fileName;
        Path dir = (outputDirOverride != null)
                ? outputDirOverride
                : (videoFile.getParentFile() != null ? videoFile.getParentFile().toPath() : Path.of("."));
        return dir.resolve(stem + effective.extension());
    }

    /**
     * Writes the requested non-destructive sidecar file next to {@code videoFile} (or into {@code outputDirOverride}).
     */
    public static Path exportToFile(
            File videoFile,
            double totalDuration,
            List<SkipSegment> skipSegments,
            ExportFormat format,
            Path outputDirOverride) throws IOException {
        Path outPath = resolveOutputPath(videoFile, format, outputDirOverride);
        if (Files.isSymbolicLink(outPath)) {
            throw new IOException("Refusing to overwrite symbolic link: " + outPath);
        }
        Path parent = outPath.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
        String content = formatContent(videoFile.getName(), totalDuration, skipSegments, format);
        Files.writeString(outPath, content, StandardCharsets.UTF_8);
        return outPath;
    }

    public static String formatMatroskaTimestamp(double seconds) {
        double safe = (Double.isFinite(seconds) && seconds > 0.0) ? seconds : 0.0;
        long totalNanos = Math.round(safe * 1_000_000_000.0);
        long hours = totalNanos / 3_600_000_000_000L;
        long remAfterHours = totalNanos % 3_600_000_000_000L;
        long minutes = remAfterHours / 60_000_000_000L;
        long remAfterMinutes = remAfterHours % 60_000_000_000L;
        long secs = remAfterMinutes / 1_000_000_000L;
        long nanos = remAfterMinutes % 1_000_000_000L;
        return String.format(Locale.US, "%02d:%02d:%02d.%09d", hours, minutes, secs, nanos);
    }

    private static List<SkipSegment> sanitizeSegments(double totalDuration, List<SkipSegment> skipSegments) {
        if (skipSegments == null || skipSegments.isEmpty()) {
            return List.of();
        }
        boolean hasBound = Double.isFinite(totalDuration) && totalDuration > 0.0;
        List<SkipSegment> cleaned = new ArrayList<>();
        for (SkipSegment seg : skipSegments) {
            if (seg == null || !Double.isFinite(seg.start()) || !Double.isFinite(seg.end())) {
                continue;
            }
            double s = Math.max(0.0, hasBound ? Math.min(totalDuration, seg.start()) : seg.start());
            double e = hasBound ? Math.min(totalDuration, seg.end()) : seg.end();
            if (e > s) {
                cleaned.add(new SkipSegment(s, e, seg.type()));
            }
        }
        cleaned.sort(Comparator.comparingDouble(SkipSegment::start).thenComparingDouble(SkipSegment::end));
        return cleaned;
    }

    private static String toJellyfinType(SkipSegment.SegmentType type) {
        if (type == null) {
            return "Commercial";
        }
        return switch (type) {
            case OP -> "Intro";
            case ED -> "Outro";
            case RECAP -> "Recap";
            case PREVIEW -> "Preview";
            case OTHER -> "Commercial";
        };
    }

    private static String toChapterTitle(SkipSegment.SegmentType type) {
        if (type == null) {
            return "Skip";
        }
        return switch (type) {
            case OP -> "Opening";
            case ED -> "Ending";
            case RECAP -> "Recap";
            case PREVIEW -> "Preview";
            case OTHER -> "Skip";
        };
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static String escapeXml(String input) {
        if (input == null) {
            return "";
        }
        return input.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static String escapeFfmetadataValue(String input) {
        if (input == null) {
            return "";
        }
        return input.replace("\\", "\\\\")
                .replace("=", "\\=")
                .replace(";", "\\;")
                .replace("#", "\\#")
                .replace("\n", "\\\n");
    }
}
