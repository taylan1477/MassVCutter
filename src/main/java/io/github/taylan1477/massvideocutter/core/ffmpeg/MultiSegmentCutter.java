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
import java.util.concurrent.TimeUnit;

/**
 * Lossless FFmpeg multi-segment slicer and concat demuxer executor.
 * Used when preserving Cold Open / Post-Credits segments around skipped OP/ED ranges.
 */
public class MultiSegmentCutter {

    private static final Logger logger = LoggerFactory.getLogger(MultiSegmentCutter.class);
    private static final long FFMPEG_TIMEOUT_MINUTES = 10;

    private final String explicitFfmpegPath;

    public MultiSegmentCutter() {
        this(null);
    }

    public MultiSegmentCutter(String ffmpegPath) {
        this.explicitFfmpegPath = (ffmpegPath != null && !ffmpegPath.isBlank()) ? ffmpegPath.trim() : null;
    }

    private String resolveFfmpegPath() {
        return explicitFfmpegPath != null ? explicitFfmpegPath : FFmpegWrapper.getExecutablePath();
    }

    public static List<String> buildSliceCommand(
            String ffmpegPath,
            String inputPath,
            String partPath,
            double startSec,
            double endSec) {
        double safeStart = Math.max(0.0, startSec);
        double duration = Math.max(0.1, endSec - safeStart);
        return List.of(
                ffmpegPath,
                "-y",
                "-v", "error",
                "-protocol_whitelist", "file,pipe",
                "-ss", String.format(Locale.US, "%.3f", safeStart),
                "-i", inputPath,
                "-t", String.format(Locale.US, "%.3f", duration),
                "-map", "0",
                "-c", "copy",
                "-avoid_negative_ts", "make_zero",
                partPath
        );
    }

    public static List<String> buildConcatCommand(String ffmpegPath, String listFilePath, String outputPath) {
        return List.of(
                ffmpegPath,
                "-y",
                "-v", "error",
                "-protocol_whitelist", "file,pipe",
                "-f", "concat",
                "-i", listFilePath,
                "-map", "0",
                "-c", "copy",
                outputPath
        );
    }

    public static String formatConcatListFile(List<Path> partPaths) {
        if (partPaths == null || partPaths.isEmpty()) {
            return "";
        }
        Path firstParent = partPaths.get(0) != null ? partPaths.get(0).toAbsolutePath().normalize().getParent() : null;
        boolean allShareParent = firstParent != null && partPaths.stream()
                .allMatch(p -> p != null && firstParent.equals(p.toAbsolutePath().normalize().getParent()));

        StringBuilder sb = new StringBuilder();
        for (Path p : partPaths) {
            if (p == null) {
                continue;
            }
            Path normalized = p.toAbsolutePath().normalize();
            String entryPath = allShareParent && normalized.getFileName() != null
                    ? normalized.getFileName().toString()
                    : normalized.toString().replace('\\', '/');
            if (entryPath.indexOf('\n') >= 0 || entryPath.indexOf('\r') >= 0 || entryPath.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("Unsafe control character in concat path");
            }
            String escaped = entryPath.replace("'", "'\\''");
            sb.append("file '").append(escaped).append("'\n");
        }
        return sb.toString();
    }

    public boolean cutSegments(String inputPath, String outputPath, List<SegmentCalculator.TimeRange> keptRanges) {
        if (inputPath == null || inputPath.isBlank() || outputPath == null || outputPath.isBlank()) {
            logger.error("Input or output path cannot be null or blank");
            return false;
        }
        if (keptRanges == null || keptRanges.isEmpty()) {
            logger.warn("No kept segments supplied for {}", inputPath);
            return false;
        }

        String ffmpeg = resolveFfmpegPath();
        if (keptRanges.size() == 1) {
            SegmentCalculator.TimeRange single = keptRanges.get(0);
            return runCommand(buildSliceCommand(ffmpeg, inputPath, outputPath, single.start(), single.end()));
        }

        String ext = VideoFormats.getExtension(inputPath);
        String suffix = VideoFormats.isSupportedExtension(ext) ? "." + ext : ".mkv";

        Path tempDir = null;
        List<Path> partPaths = new ArrayList<>();
        try {
            tempDir = Files.createTempDirectory("mvc-concat-");
            for (int i = 0; i < keptRanges.size(); i++) {
                SegmentCalculator.TimeRange range = keptRanges.get(i);
                Path partPath = tempDir.resolve("part_" + i + suffix);
                partPaths.add(partPath);

                boolean sliced = runCommand(
                        buildSliceCommand(ffmpeg, inputPath, partPath.toAbsolutePath().toString(), range.start(), range.end()));
                if (!sliced || !Files.exists(partPath) || Files.size(partPath) == 0) {
                    logger.error("Failed slicing kept range {} [{} - {}] for {}", i, range.start(), range.end(), inputPath);
                    return false;
                }
            }

            Path listFile = tempDir.resolve("concat.txt");
            Files.writeString(listFile, formatConcatListFile(partPaths), StandardCharsets.UTF_8);

            boolean merged = runCommand(
                    buildConcatCommand(ffmpeg, listFile.toAbsolutePath().toString(), outputPath));
            if (!merged) {
                logger.error("FFmpeg concat failed for {}", outputPath);
                return false;
            }
            logger.info("Multi-segment concat succeeded ({} slices) -> {}", keptRanges.size(), outputPath);
            return true;
        } catch (IOException e) {
            logger.error("Multi-segment cut I/O error for {}: {}", inputPath, e.getMessage());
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
                logger.error("FFmpeg multi-segment command timed out");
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
            logger.error("Failed to execute FFmpeg command: {}", e.getMessage());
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
