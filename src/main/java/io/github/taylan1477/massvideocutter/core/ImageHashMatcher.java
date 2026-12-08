package io.github.taylan1477.massvideocutter.core;

import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Matches video frames against reference images using 64-bit Difference Hashing (dHash).
 * Extracts candidate frames via FFmpeg with fast keyframe seeking ({@code -ss} before {@code -i})
 * or an injectable {@link FrameSupplier} for testing.
 */
public class ImageHashMatcher {

    private static final Logger logger = LoggerFactory.getLogger(ImageHashMatcher.class);

    private static final int HASH_WIDTH = 9;
    private static final int HASH_HEIGHT = 8;
    private static final int TOTAL_BITS = 64;
    private static final long FRAME_EXTRACT_TIMEOUT_SECONDS = 10;

    /**
     * Supplies a decoded frame for a given video file and timestamp in seconds.
     */
    @FunctionalInterface
    public interface FrameSupplier {
        Optional<BufferedImage> getFrame(File videoFile, double timestampSec);
    }

    private final FrameSupplier frameSupplier;

    /**
     * Creates a matcher backed by FFmpeg frame extraction.
     */
    public ImageHashMatcher() {
        this(ImageHashMatcher::extractFrameWithFfmpeg);
    }

    /**
     * Creates a matcher with a custom {@link FrameSupplier} (e.g., for unit tests).
     *
     * @param frameSupplier frame provider to query during timestamp search
     */
    public ImageHashMatcher(FrameSupplier frameSupplier) {
        this.frameSupplier = Objects.requireNonNull(frameSupplier, "frameSupplier must not be null");
    }

    /**
     * Computes a 64-bit Difference Hash (dHash) for the given image by scaling to 9x8 grayscale
     * and comparing adjacent horizontal pixel luminances ({@code lum(x, y) > lum(x + 1, y)}).
     *
     * @param image source image (must not be null)
     * @return 64-bit perceptual difference hash
     */
    public static long computeDHash(BufferedImage image) {
        if (image == null) {
            throw new IllegalArgumentException("image must not be null");
        }

        BufferedImage gray = new BufferedImage(HASH_WIDTH, HASH_HEIGHT, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g2d = gray.createGraphics();
        try {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2d.drawImage(image, 0, 0, HASH_WIDTH, HASH_HEIGHT, null);
        } finally {
            g2d.dispose();
        }

        WritableRaster raster = gray.getRaster();
        long hash = 0L;
        for (int y = 0; y < HASH_HEIGHT; y++) {
            for (int x = 0; x < HASH_WIDTH - 1; x++) {
                int leftLum = raster.getSample(x, y, 0);
                int rightLum = raster.getSample(x + 1, y, 0);
                hash <<= 1;
                if (leftLum > rightLum) {
                    hash |= 1L;
                }
            }
        }
        return hash;
    }

    /**
     * Computes the Hamming distance between two 64-bit hashes.
     *
     * @param hashA first hash
     * @param hashB second hash
     * @return number of differing bits in {@code [0, 64]}
     */
    public static int hammingDistance(long hashA, long hashB) {
        return Long.bitCount(hashA ^ hashB);
    }

    /**
     * Computes normalized similarity between two 64-bit hashes in {@code [0.0, 1.0]}.
     *
     * @param hashA first hash
     * @param hashB second hash
     * @return {@code 1.0 - (hammingDistance / 64.0)}
     */
    public static double similarity(long hashA, long hashB) {
        return 1.0 - (hammingDistance(hashA, hashB) / (double) TOTAL_BITS);
    }

    /**
     * Searches a video time range at fixed steps for the frame that best matches {@code referenceImage}
     * with at least {@code minSimilarity}.
     *
     * @param videoFile       target video file
     * @param referenceImage  reference frame to match against
     * @param startSearchSec  inclusive start timestamp in seconds ({@code >= 0})
     * @param endSearchSec    inclusive end timestamp in seconds ({@code >= startSearchSec})
     * @param stepSec         sampling interval in seconds ({@code > 0})
     * @param minSimilarity   minimum dHash similarity threshold in {@code [0.0, 1.0]}
     * @return timestamp of the best matching frame, or empty if no frame meets {@code minSimilarity}
     */
    public Optional<Double> findReferenceTimestamp(
            File videoFile,
            BufferedImage referenceImage,
            double startSearchSec,
            double endSearchSec,
            double stepSec,
            double minSimilarity) {
        if (videoFile == null) {
            throw new IllegalArgumentException("videoFile must not be null");
        }
        if (referenceImage == null) {
            throw new IllegalArgumentException("referenceImage must not be null");
        }
        if (!Double.isFinite(startSearchSec) || startSearchSec < 0.0) {
            throw new IllegalArgumentException("startSearchSec must be finite and >= 0");
        }
        if (!Double.isFinite(endSearchSec) || endSearchSec < startSearchSec) {
            throw new IllegalArgumentException("endSearchSec must be finite and >= startSearchSec");
        }
        if (!Double.isFinite(stepSec) || stepSec <= 0.0) {
            throw new IllegalArgumentException("stepSec must be finite and > 0");
        }
        if (!Double.isFinite(minSimilarity) || minSimilarity < 0.0 || minSimilarity > 1.0) {
            throw new IllegalArgumentException("minSimilarity must be in [0.0, 1.0]");
        }

        long referenceHash = computeDHash(referenceImage);
        Double bestTimestamp = null;
        double bestSimilarity = -1.0;

        int stepIndex = 0;
        while (true) {
            double rawTimestamp = startSearchSec + stepIndex * stepSec;
            if (rawTimestamp > endSearchSec + 1e-9) {
                break;
            }
            double timestamp = Math.min(rawTimestamp, endSearchSec);
            Optional<BufferedImage> candidateFrame = frameSupplier.getFrame(videoFile, timestamp);
            if (candidateFrame != null && candidateFrame.isPresent()) {
                long candidateHash = computeDHash(candidateFrame.get());
                double sim = similarity(referenceHash, candidateHash);
                if (sim >= minSimilarity && sim > bestSimilarity) {
                    bestSimilarity = sim;
                    bestTimestamp = timestamp;
                }
            }
            stepIndex++;
        }

        return Optional.ofNullable(bestTimestamp);
    }

    /**
     * Extracts a single PNG frame from {@code videoFile} at {@code timestampSec} using FFmpeg
     * with {@code -ss} before {@code -i} for fast keyframe seeking.
     *
     * @param videoFile    source video file
     * @param timestampSec target timestamp in seconds
     * @return decoded {@link BufferedImage}, or empty if extraction fails
     */
    public static Optional<BufferedImage> extractFrameWithFfmpeg(File videoFile, double timestampSec) {
        if (videoFile == null || !videoFile.isFile()) {
            return Optional.empty();
        }

        double safeTime = Math.max(0.0, Double.isFinite(timestampSec) ? timestampSec : 0.0);
        List<String> cmd = List.of(
                FFmpegWrapper.getExecutablePath(),
                "-v", "error",
                "-ss", String.format(Locale.US, "%.3f", safeTime),
                "-i", videoFile.getAbsolutePath(),
                "-frames:v", "1",
                "-f", "image2pipe",
                "-vcodec", "png",
                "-"
        );

        Process process = null;
        try {
            process = new ProcessBuilder(cmd)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();

            byte[] pngBytes;
            try (InputStream is = process.getInputStream();
                 ByteArrayOutputStream baos = new ByteArrayOutputStream(65_536)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = is.read(buffer)) != -1) {
                    baos.write(buffer, 0, read);
                }
                pngBytes = baos.toByteArray();
            }

            boolean finished = process.waitFor(FRAME_EXTRACT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                logger.warn("FFmpeg frame extraction timed out for {} at {}s", videoFile.getName(), safeTime);
                return Optional.empty();
            }

            if (process.exitValue() != 0 || pngBytes.length == 0) {
                logger.debug("FFmpeg frame extraction failed (exit={}, bytes={}) for {} at {}s",
                        process.exitValue(), pngBytes.length, videoFile.getName(), safeTime);
                return Optional.empty();
            }

            return Optional.ofNullable(ImageIO.read(new ByteArrayInputStream(pngBytes)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return Optional.empty();
        } catch (IOException e) {
            logger.debug("FFmpeg frame extraction error for {} at {}s: {}",
                    videoFile.getName(), safeTime, e.getMessage());
            if (process != null) {
                process.destroyForcibly();
            }
            return Optional.empty();
        }
    }
}
