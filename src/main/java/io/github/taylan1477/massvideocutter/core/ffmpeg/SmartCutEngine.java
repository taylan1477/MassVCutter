package io.github.taylan1477.massvideocutter.core.ffmpeg;

import io.github.taylan1477.massvideocutter.core.SegmentCalculator;
import io.github.taylan1477.massvideocutter.util.VideoFormats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Keyframe-aware Smart Cut engine.
 * Re-encodes only the leading non-keyframe boundary GOP up to the next source keyframe
 * using matching codec parameters, stream-copies the remainder of each slice, and stitches
 * parts losslessly with the FFmpeg concat demuxer.
 */
public class SmartCutEngine {

    private static final Logger logger = LoggerFactory.getLogger(SmartCutEngine.class);

    public static final double KEYFRAME_TOLERANCE_SEC = 0.05;
    public static final double MIN_COPY_BODY_SEC = 0.25;
    public static final double KEYFRAME_SEARCH_WINDOW_SEC = 15.0;
    public static final double PRE_SEEK_MARGIN_SEC = 5.0;
    private static final long FFMPEG_TIMEOUT_MINUTES = 10;

    public enum CutMode {
        COPY,
        REENCODE
    }

    public record CutPiece(double startSec, double endSec, CutMode mode) {
        public double duration() {
            return Math.max(0.0, endSec - startSec);
        }
    }

    private final String explicitFfmpegPath;
    private final KeyframeProber prober;
    private final MultiSegmentCutter fallbackCutter;

    public SmartCutEngine() {
        this(null, new KeyframeProber(), new MultiSegmentCutter());
    }

    public SmartCutEngine(String ffmpegPath, KeyframeProber prober, MultiSegmentCutter fallbackCutter) {
        this.explicitFfmpegPath = (ffmpegPath != null && !ffmpegPath.isBlank()) ? ffmpegPath.trim() : null;
        this.prober = prober != null ? prober : new KeyframeProber();
        this.fallbackCutter = fallbackCutter != null ? fallbackCutter : new MultiSegmentCutter(this.explicitFfmpegPath);
    }

    private String resolveFfmpegPath() {
        return explicitFfmpegPath != null ? explicitFfmpegPath : FFmpegWrapper.getExecutablePath();
    }

    /**
     * Plans how a single kept {@link SegmentCalculator.TimeRange} should be split into
     * boundary {@link CutMode#REENCODE} and body {@link CutMode#COPY} pieces given nearby keyframes.
     */
    public static List<CutPiece> planRange(SegmentCalculator.TimeRange range, List<Double> keyframes) {
        if (range == null || range.duration() <= 0.0) {
            return List.of();
        }
        double start = range.start();
        double end = range.end();

        if (start <= KEYFRAME_TOLERANCE_SEC) {
            return List.of(new CutPiece(0.0, end, CutMode.COPY));
        }

        if (keyframes != null && !keyframes.isEmpty()) {
            for (double kf : keyframes) {
                if (Double.isFinite(kf) && Math.abs(kf - start) <= KEYFRAME_TOLERANCE_SEC) {
                    return List.of(new CutPiece(kf, end, CutMode.COPY));
                }
            }

            Double nextKf = null;
            for (double kf : keyframes) {
                if (Double.isFinite(kf) && kf > start + KEYFRAME_TOLERANCE_SEC) {
                    nextKf = kf;
                    break;
                }
            }

            if (nextKf != null) {
                if (nextKf < end - MIN_COPY_BODY_SEC) {
                    return List.of(
                            new CutPiece(start, nextKf, CutMode.REENCODE),
                            new CutPiece(nextKf, end, CutMode.COPY)
                    );
                }
                return List.of(new CutPiece(start, end, CutMode.REENCODE));
            }

            if (range.duration() <= KEYFRAME_SEARCH_WINDOW_SEC) {
                return List.of(new CutPiece(start, end, CutMode.REENCODE));
            }
        }

        return List.of(new CutPiece(start, end, CutMode.COPY));
    }

    /**
     * Maps an ffprobe {@code codec_name} to its corresponding FFmpeg software encoder.
     */
    public static Optional<String> resolveVideoEncoder(String codecName) {
        if (codecName == null || codecName.isBlank()) {
            return Optional.empty();
        }
        return switch (codecName.trim().toLowerCase(Locale.ROOT)) {
            case "h264", "avc1" -> Optional.of("libx264");
            case "hevc", "h265" -> Optional.of("libx265");
            case "vp9" -> Optional.of("libvpx-vp9");
            case "mpeg4" -> Optional.of("mpeg4");
            default -> Optional.empty();
        };
    }

    /**
     * Maps ffprobe H.264 profile strings (e.g., {@code "High 10"}, {@code "Main"}) to {@code libx264 -profile:v}.
     */
    public static Optional<String> mapH264Profile(String ffprobeProfile) {
        if (ffprobeProfile == null || ffprobeProfile.isBlank()) {
            return Optional.empty();
        }
        String normalized = ffprobeProfile.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains("baseline")) {
            return Optional.of("baseline");
        }
        if (normalized.contains("main")) {
            return Optional.of("main");
        }
        if (normalized.contains("high 4:4:4")) {
            return Optional.of("high444");
        }
        if (normalized.contains("high 4:2:2")) {
            return Optional.of("high422");
        }
        if (normalized.contains("high 10")) {
            return Optional.of("high10");
        }
        if (normalized.contains("high")) {
            return Optional.of("high");
        }
        return Optional.empty();
    }

    /**
     * Builds audio encoding arguments matching the source audio stream, or {@code -an} if silent.
     */
    public static List<String> resolveAudioEncoderArgs(KeyframeProber.StreamProfile profile) {
        if (profile == null || !profile.hasAudio()) {
            return List.of("-an");
        }
        List<String> args = new ArrayList<>();
        String codec = profile.audioCodec() != null ? profile.audioCodec().toLowerCase(Locale.ROOT) : "";
        String encoder = switch (codec) {
            case "aac" -> "aac";
            case "opus" -> "libopus";
            case "ac3" -> "ac3";
            case "eac3" -> "eac3";
            case "mp3" -> "libmp3lame";
            case "flac" -> "flac";
            case "vorbis" -> "libvorbis";
            default -> "copy";
        };
        args.add("-c:a");
        args.add(encoder);
        if (!"copy".equals(encoder)) {
            if (profile.audioSampleRate() > 0) {
                args.add("-ar");
                args.add(String.valueOf(profile.audioSampleRate()));
            }
            if (profile.audioChannels() > 0) {
                args.add("-ac");
                args.add(String.valueOf(profile.audioChannels()));
            }
        }
        return args;
    }

    /**
     * Builds an FFmpeg command that double-seeks and re-encodes a short boundary piece
     * while matching the source container's video/audio/subtitle stream layout.
     */
    public static List<String> buildReencodeBoundaryCommand(
            String ffmpegPath,
            String inputPath,
            String partPath,
            double startSec,
            double endSec,
            KeyframeProber.StreamProfile profile) {
        double safeStart = Math.max(0.0, startSec);
        double preSeek = Math.max(0.0, safeStart - PRE_SEEK_MARGIN_SEC);
        double accurateOffset = Math.max(0.0, safeStart - preSeek);
        double duration = Math.max(0.04, endSec - safeStart);

        String videoEncoder = resolveVideoEncoder(profile != null ? profile.videoCodec() : null)
                .orElse("libx264");

        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpegPath);
        cmd.add("-y");
        cmd.add("-v");
        cmd.add("error");
        if (preSeek > 0.0) {
            cmd.add("-ss");
            cmd.add(String.format(Locale.US, "%.3f", preSeek));
        }
        cmd.add("-i");
        cmd.add(inputPath);
        if (accurateOffset > 0.0) {
            cmd.add("-ss");
            cmd.add(String.format(Locale.US, "%.3f", accurateOffset));
        }
        cmd.add("-t");
        cmd.add(String.format(Locale.US, "%.3f", duration));

        appendCommonStreamMaps(cmd, profile);

        cmd.add("-c:v");
        cmd.add(videoEncoder);
        if ("libx264".equals(videoEncoder)) {
            cmd.add("-crf");
            cmd.add("16");
            cmd.add("-preset");
            cmd.add("medium");
            mapH264Profile(profile != null ? profile.videoProfile() : null).ifPresent(p -> {
                cmd.add("-profile:v");
                cmd.add(p);
            });
        } else if ("libx265".equals(videoEncoder)) {
            cmd.add("-crf");
            cmd.add("18");
            cmd.add("-preset");
            cmd.add("medium");
        } else if ("libvpx-vp9".equals(videoEncoder)) {
            cmd.add("-crf");
            cmd.add("20");
            cmd.add("-b:v");
            cmd.add("0");
        }

        if (profile != null && profile.pixFmt() != null && profile.pixFmt().matches("^[a-zA-Z0-9_]+$")) {
            cmd.add("-pix_fmt");
            cmd.add(profile.pixFmt());
        }
        if (profile != null && profile.frameRate() != null && profile.frameRate().matches("^\\d+(?:/\\d+)?$")) {
            cmd.add("-r");
            cmd.add(profile.frameRate());
        }

        String ext = VideoFormats.getExtension(partPath);
        if (("mp4".equals(ext) || "mov".equals(ext)) && profile != null && profile.videoTimescale() > 0) {
            cmd.add("-video_track_timescale");
            cmd.add(String.valueOf(profile.videoTimescale()));
        }

        if (profile != null && profile.hasAudio()) {
            cmd.addAll(resolveAudioEncoderArgs(profile));
        }
        if (profile != null && profile.hasSubtitles()) {
            cmd.add("-c:s");
            cmd.add("copy");
        }
        cmd.add("-avoid_negative_ts");
        cmd.add("make_zero");
        cmd.add(partPath);
        return cmd;
    }

    /**
     * Builds a stream-copy FFmpeg command whose stream mapping matches
     * {@link #buildReencodeBoundaryCommand} so concat demuxer stream tables align cleanly.
     */
    public static List<String> buildCopySliceCommand(
            String ffmpegPath,
            String inputPath,
            String partPath,
            double startSec,
            double endSec,
            KeyframeProber.StreamProfile profile) {
        double safeStart = Math.max(0.0, startSec);
        double duration = Math.max(0.1, endSec - safeStart);
        double preSeek = safeStart > KEYFRAME_TOLERANCE_SEC ? Math.max(0.0, safeStart - PRE_SEEK_MARGIN_SEC) : 0.0;
        // Nudge post-input seek back by 1ms when seeking to a keyframe so float rounding never skips that IDR packet.
        double accurateOffset = (safeStart > KEYFRAME_TOLERANCE_SEC)
                ? Math.max(0.0, safeStart - preSeek - 0.001)
                : 0.0;

        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpegPath);
        cmd.add("-y");
        cmd.add("-v");
        cmd.add("error");
        cmd.add("-protocol_whitelist");
        cmd.add("file,pipe");
        cmd.add("-ss");
        cmd.add(String.format(Locale.US, "%.3f", preSeek));
        cmd.add("-i");
        cmd.add(inputPath);
        if (accurateOffset > 0.0) {
            cmd.add("-ss");
            cmd.add(String.format(Locale.US, "%.3f", accurateOffset));
        }
        cmd.add("-t");
        cmd.add(String.format(Locale.US, "%.3f", duration));
        appendCommonStreamMaps(cmd, profile);
        cmd.add("-c");
        cmd.add("copy");
        cmd.add("-avoid_negative_ts");
        cmd.add("make_zero");
        cmd.add(partPath);
        return cmd;
    }

    private static void appendCommonStreamMaps(List<String> cmd, KeyframeProber.StreamProfile profile) {
        if (profile == null) {
            cmd.add("-map");
            cmd.add("0");
            return;
        }
        cmd.add("-map");
        cmd.add("0:v:0");
        if (profile.hasAudio()) {
            cmd.add("-map");
            cmd.add("0:a?");
        }
        if (profile.hasSubtitles()) {
            cmd.add("-map");
            cmd.add("0:s?");
        }
    }

    /**
     * Executes keyframe-aware Smart Cut across one or more kept {@link SegmentCalculator.TimeRange} slices.
     */
    public boolean smartCut(String inputPath, String outputPath, List<SegmentCalculator.TimeRange> keptRanges) {
        if (inputPath == null || inputPath.isBlank() || outputPath == null || outputPath.isBlank()) {
            logger.error("Input or output path cannot be null or blank");
            return false;
        }
        if (keptRanges == null || keptRanges.isEmpty()) {
            logger.warn("No kept segments supplied for Smart Cut on {}", inputPath);
            return false;
        }

        Optional<KeyframeProber.StreamProfile> profileOpt = prober.probeStreamProfile(inputPath);
        if (profileOpt.isEmpty() || resolveVideoEncoder(profileOpt.get().videoCodec()).isEmpty()) {
            logger.info("Smart Cut falling back to stream copy for {} (unsupported codec or unreadable profile)", inputPath);
            return fallbackCutter.cutSegments(inputPath, outputPath, keptRanges);
        }
        KeyframeProber.StreamProfile profile = profileOpt.get();

        List<CutPiece> pieces = new ArrayList<>();
        for (SegmentCalculator.TimeRange range : keptRanges) {
            List<Double> keyframes = (range.start() <= KEYFRAME_TOLERANCE_SEC)
                    ? List.of()
                    : prober.findKeyframesNear(inputPath, range.start(), KEYFRAME_SEARCH_WINDOW_SEC);
            pieces.addAll(planRange(range, keyframes));
        }

        if (pieces.isEmpty()) {
            return false;
        }

        String ffmpeg = resolveFfmpegPath();
        if (pieces.size() == 1) {
            CutPiece single = pieces.get(0);
            List<String> cmd = single.mode() == CutMode.REENCODE
                    ? buildReencodeBoundaryCommand(ffmpeg, inputPath, outputPath, single.startSec(), single.endSec(), profile)
                    : buildCopySliceCommand(ffmpeg, inputPath, outputPath, single.startSec(), single.endSec(), profile);
            logger.info("Smart Cut single piece ({}) [{}-{}] -> {}", single.mode(), single.startSec(), single.endSec(), outputPath);
            return runCommand(cmd);
        }

        String ext = VideoFormats.getExtension(outputPath);
        if (!VideoFormats.isSupportedExtension(ext)) {
            ext = VideoFormats.getExtension(inputPath);
        }
        String suffix = VideoFormats.isSupportedExtension(ext) ? "." + ext : ".mkv";

        Path tempDir = null;
        List<Path> partPaths = new ArrayList<>();
        try {
            tempDir = Files.createTempDirectory("mvc-smartcut-");
            for (int i = 0; i < pieces.size(); i++) {
                CutPiece piece = pieces.get(i);
                Path partPath = tempDir.resolve("part_" + i + suffix);
                partPaths.add(partPath);
                String partPathStr = partPath.toAbsolutePath().toString();

                List<String> cmd = piece.mode() == CutMode.REENCODE
                        ? buildReencodeBoundaryCommand(ffmpeg, inputPath, partPathStr, piece.startSec(), piece.endSec(), profile)
                        : buildCopySliceCommand(ffmpeg, inputPath, partPathStr, piece.startSec(), piece.endSec(), profile);

                boolean ok = runCommand(cmd);
                if (!ok || !Files.exists(partPath) || Files.size(partPath) == 0) {
                    logger.error("Smart Cut failed producing piece {} ({} [{}-{}]) for {}",
                            i, piece.mode(), piece.startSec(), piece.endSec(), inputPath);
                    return false;
                }
            }

            Path listFile = tempDir.resolve("concat.txt");
            Files.writeString(listFile, MultiSegmentCutter.formatConcatListFile(partPaths), StandardCharsets.UTF_8);

            boolean merged = runCommand(
                    MultiSegmentCutter.buildConcatCommand(ffmpeg, listFile.toAbsolutePath().toString(), outputPath));
            if (!merged) {
                logger.error("Smart Cut concat failed for {}", outputPath);
                return false;
            }
            logger.info("Smart Cut succeeded ({} piece(s)) -> {}", pieces.size(), outputPath);
            return true;
        } catch (IOException e) {
            logger.error("Smart Cut I/O error for {}: {}", inputPath, e.getMessage());
            return false;
        } finally {
            cleanupTempDir(tempDir);
        }
    }

    protected boolean runCommand(List<String> command) {
        Process process = null;
        try {
            process = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            boolean finished = process.waitFor(FFMPEG_TIMEOUT_MINUTES, TimeUnit.MINUTES);
            if (!finished) {
                logger.error("Smart Cut FFmpeg command timed out");
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return false;
        } catch (IOException e) {
            logger.error("Failed to execute Smart Cut FFmpeg command: {}", e.getMessage());
            if (process != null) {
                process.destroyForcibly();
            }
            return false;
        }
    }

    private static void cleanupTempDir(Path tempDir) {
        if (tempDir == null || !Files.exists(tempDir)) {
            return;
        }
        try (var stream = Files.walk(tempDir)) {
            stream.sorted((a, b) -> b.compareTo(a))
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException ignored) {
        }
    }
}
