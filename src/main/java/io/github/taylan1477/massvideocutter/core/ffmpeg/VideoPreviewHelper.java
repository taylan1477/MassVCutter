package io.github.taylan1477.massvideocutter.core.ffmpeg;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Hybrid preview engine for formats JavaFX MediaPlayer cannot play natively (MKV, AVI, WEBM, TS, etc.):
 * 1) H.264 streams: fast remux to a cached temporary MP4 for full live playback.
 * 2) Non-H.264 streams (HEVC, VP9, AV1, etc.): instant in-memory FFmpeg frame extraction on seek/marker drag.
 */
public final class VideoPreviewHelper {

    private static final Logger logger = LoggerFactory.getLogger(VideoPreviewHelper.class);
    private static volatile Path privatePreviewDir;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(VideoPreviewHelper::cleanupPreviewCache, "preview-cache-cleanup"));
    }

    private static synchronized Path getOrCreatePreviewDir() throws IOException {
        if (privatePreviewDir == null || !Files.isDirectory(privatePreviewDir)) {
            privatePreviewDir = Files.createTempDirectory("mvc-preview-");
        }
        return privatePreviewDir;
    }

    private VideoPreviewHelper() {}

    public record ProbeInfo(double durationSeconds, String videoCodec, String audioCodec) {
        public ProbeInfo(double durationSeconds, String videoCodec) {
            this(durationSeconds, videoCodec, "");
        }

        public boolean isH264() {
            return "h264".equalsIgnoreCase(videoCodec);
        }

        public boolean isJavaFxCompatibleAudio() {
            return "aac".equalsIgnoreCase(audioCodec) || "mp3".equalsIgnoreCase(audioCodec);
        }
    }

    private static String getFfmpegPath() {
        return FFmpegWrapper.getExecutablePath();
    }

    private static String getFfprobePath() {
        return FFmpegWrapper.getFfprobePath();
    }

    /**
     * Probes video duration, primary video codec, and primary audio codec in a single ffprobe call.
     */
    public static ProbeInfo probe(File file) {
        if (file == null || !file.isFile()) {
            return new ProbeInfo(0, "", "");
        }

        double duration = 0;
        String videoCodec = "";
        String audioCodec = "";

        List<String> cmd = List.of(
                getFfprobePath(),
                "-v", "error",
                "-show_entries", "stream=codec_type,codec_name:format=duration",
                "-of", "default=noprint_wrappers=1",
                file.getAbsolutePath()
        );

        try {
            Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                String pendingCodec = "";
                String pendingType = "";
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.startsWith("codec_name=")) {
                        pendingCodec = line.substring("codec_name=".length()).trim().toLowerCase(Locale.ROOT);
                    } else if (line.startsWith("codec_type=")) {
                        pendingType = line.substring("codec_type=".length()).trim().toLowerCase(Locale.ROOT);
                    } else if (line.startsWith("duration=")) {
                        String val = line.substring("duration=".length()).trim();
                        if (!val.isEmpty() && !val.equalsIgnoreCase("N/A")) {
                            try {
                                duration = Double.parseDouble(val);
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }

                    if (!pendingCodec.isEmpty() && !pendingType.isEmpty()) {
                        if ("video".equals(pendingType) && videoCodec.isEmpty()) {
                            videoCodec = pendingCodec;
                        } else if ("audio".equals(pendingType) && audioCodec.isEmpty()) {
                            audioCodec = pendingCodec;
                        }
                        pendingCodec = "";
                        pendingType = "";
                    }
                }
            }
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (Exception e) {
            logger.warn("ffprobe failed for {}: {}", file.getName(), e.getMessage());
        }

        return new ProbeInfo(duration, videoCodec, audioCodec);
    }

    /**
     * Fast-remuxes an H.264 video into a cached temporary MP4 so JavaFX MediaPlayer can play it live.
     * Uses pure stream copy when audio is already JavaFX-compatible (AAC/MP3).
     */
    public static File remuxToPreviewMp4(File sourceFile) {
        return remuxToPreviewMp4(sourceFile, probe(sourceFile).isJavaFxCompatibleAudio());
    }

    public static File remuxToPreviewMp4(File sourceFile, boolean copyAudio) {
        if (sourceFile == null || !sourceFile.isFile()) {
            return null;
        }

        Path partPath = null;
        Process process = null;
        try {
            Path previewDir = getOrCreatePreviewDir();
            String key = cacheKey(sourceFile);
            Path targetPath = previewDir.resolve(key + ".mp4");
            File targetFile = targetPath.toFile();

            if (targetFile.exists() && targetFile.length() > 0) {
                logger.debug("Using cached preview MP4: {}", targetFile.getName());
                return targetFile;
            }

            // Write to temp file first, then atomically rename to avoid serving half-written cache
            partPath = previewDir.resolve(key + ".part.mp4");
            List<String> cmd = buildRemuxCommand(getFfmpegPath(), sourceFile, partPath, copyAudio);

            logger.info("Remuxing H.264 preview (copyAudio={}) for {}: {}", copyAudio, sourceFile.getName(), targetFile.getName());
            process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                while (reader.readLine() != null) {
                    // Drain output to prevent buffer deadlock
                }
            }

            boolean finished = process.waitFor(120, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                logger.warn("Preview remux timed out for {}", sourceFile.getName());
                return null;
            }

            if (process.exitValue() != 0 || !Files.exists(partPath) || Files.size(partPath) == 0) {
                logger.warn("Preview remux failed (exit={}) for {}", process.exitValue(), sourceFile.getName());
                return null;
            }

            Files.move(partPath, targetPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            partPath = null;
            targetFile.deleteOnExit();
            return targetFile;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            logger.warn("Preview remux error for {}: {}", sourceFile.getName(), e.getMessage());
            return null;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
            if (partPath != null) {
                try {
                    Files.deleteIfExists(partPath);
                } catch (IOException ignored) {
                }
            }
        }
    }

    public static List<String> buildRemuxCommand(String ffmpegPath, File sourceFile, Path outputPath, boolean copyAudio) {
        if (copyAudio) {
            return List.of(
                    ffmpegPath,
                    "-y",
                    "-protocol_whitelist", "file,pipe",
                    "-i", sourceFile.getAbsolutePath(),
                    "-map", "0:v:0",
                    "-map", "0:a:0?",
                    "-c:v", "copy",
                    "-c:a", "copy",
                    outputPath.toString()
            );
        }
        return List.of(
                ffmpegPath,
                "-y",
                "-protocol_whitelist", "file,pipe",
                "-i", sourceFile.getAbsolutePath(),
                "-map", "0:v:0",
                "-map", "0:a:0?",
                "-c:v", "copy",
                "-c:a", "aac",
                "-b:a", "128k",
                outputPath.toString()
        );
    }

    /**
     * Extracts a single JPEG frame at the requested timestamp directly into memory (no temp files).
     * Works with any codec supported by FFmpeg (HEVC, VP9, AV1, MPEG-4, etc.).
     */
    public static byte[] extractFrameJpeg(File sourceFile, double timeSeconds) {
        if (sourceFile == null || !sourceFile.isFile()) {
            return null;
        }
        double safeTime = Math.max(0.0, timeSeconds);
        List<String> cmd = List.of(
                getFfmpegPath(),
                "-v", "error",
                "-ss", String.format(Locale.US, "%.3f", safeTime),
                "-i", sourceFile.getAbsolutePath(),
                "-frames:v", "1",
                "-q:v", "4",
                "-vf", "scale='min(700,iw)':-2",
                "-f", "image2pipe",
                "-vcodec", "mjpeg",
                "pipe:1"
        );

        Process process = null;
        try {
            process = new ProcessBuilder(cmd)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();

            ByteArrayOutputStream baos = new ByteArrayOutputStream(32_768);
            try (InputStream is = process.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
            }

            boolean finished = process.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return null;
            }

            byte[] data = baos.toByteArray();
            return (process.exitValue() == 0 && data.length > 0) ? data : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) process.destroyForcibly();
            return null;
        } catch (IOException e) {
            logger.debug("Frame extraction failed for {} at {}s: {}", sourceFile.getName(), safeTime, e.getMessage());
            return null;
        }
    }

    private static String cacheKey(File file) throws Exception {
        String raw = file.getAbsolutePath() + "|" + file.length() + "|" + file.lastModified();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < 8; i++) {
            sb.append(String.format("%02x", digest[i]));
        }
        return sb.toString();
    }

    public static void cleanupPreviewCache() {
        Path dir = privatePreviewDir;
        if (dir == null) {
            return;
        }
        try {
            if (Files.isDirectory(dir)) {
                try (var stream = Files.list(dir)) {
                    stream.forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    });
                }
                Files.deleteIfExists(dir);
            }
        } catch (IOException ignored) {
        }
    }
}
