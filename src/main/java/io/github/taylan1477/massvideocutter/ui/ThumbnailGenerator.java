package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import javafx.scene.image.Image;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Generates cached timeline preview thumbnail strips using FFmpeg (-ss before -i).
 */
public class ThumbnailGenerator {

    private static final Logger logger = LoggerFactory.getLogger(ThumbnailGenerator.class);
    private final Map<String, List<Image>> cache = new ConcurrentHashMap<>();

    public CompletableFuture<List<Image>> generateStripAsync(File videoFile, double durationSeconds, int count) {
        if (videoFile == null || durationSeconds <= 0 || count <= 0) {
            return CompletableFuture.completedFuture(Collections.emptyList());
        }
        String cacheKey = videoFile.getAbsolutePath() + "|" + count;
        List<Image> cached = cache.get(cacheKey);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }

        return CompletableFuture.supplyAsync(() -> {
            List<Image> frames = generateStrip(videoFile, durationSeconds, count);
            if (!frames.isEmpty()) {
                cache.put(cacheKey, frames);
            }
            return frames;
        });
    }

    public List<Image> generateStrip(File videoFile, double durationSeconds, int count) {
        if (videoFile == null || !videoFile.exists() || durationSeconds <= 0 || count <= 0) {
            return Collections.emptyList();
        }
        List<Image> thumbnails = new ArrayList<>();
        double step = durationSeconds / (count + 1);
        String ffmpeg = FFmpegWrapper.getExecutablePath();

        for (int i = 1; i <= count; i++) {
            double timestamp = i * step;
            try {
                byte[] bytes = extractSingleThumbnail(ffmpeg, videoFile, timestamp);
                if (bytes != null && bytes.length > 0) {
                    thumbnails.add(new Image(new ByteArrayInputStream(bytes)));
                }
            } catch (Exception e) {
                logger.debug("Thumbnail extraction skipped at {}s for {}: {}", timestamp, videoFile.getName(), e.getMessage());
            }
        }
        return thumbnails;
    }

    private byte[] extractSingleThumbnail(String ffmpeg, File videoFile, double timestampSeconds) throws Exception {
        List<String> cmd = List.of(
                ffmpeg,
                "-v", "error",
                "-ss", String.format(java.util.Locale.US, "%.2f", timestampSeconds),
                "-i", videoFile.getAbsolutePath(),
                "-frames:v", "1",
                "-vf", "scale=120:-1",
                "-f", "image2pipe",
                "-vcodec", "mjpeg",
                "-"
        );

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(false);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = pb.start();
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (InputStream is = process.getInputStream()) {
                is.transferTo(baos);
            }
            boolean finished = process.waitFor(8, TimeUnit.SECONDS);
            if (!finished || process.exitValue() != 0) {
                process.destroyForcibly();
                return null;
            }
            return baos.toByteArray();
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    public void clearCache() {
        cache.clear();
    }
}
