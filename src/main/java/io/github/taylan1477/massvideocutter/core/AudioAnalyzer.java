package io.github.taylan1477.massvideocutter.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Parses FFmpeg silencedetect filter stderr output to find silence segments.
 */
public class AudioAnalyzer {

    private static final Logger logger = LoggerFactory.getLogger(AudioAnalyzer.class);
    public static final long DEFAULT_TIMEOUT_MILLIS = 180_000L;

    private final long timeoutMillis;

    public AudioAnalyzer() {
        this(DEFAULT_TIMEOUT_MILLIS);
    }

    public AudioAnalyzer(long timeoutMillis) {
        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException("timeoutMillis must be > 0");
        }
        this.timeoutMillis = timeoutMillis;
    }

    public List<SilenceSegment> analyzeSilenceFromProcess(Process ffmpegProcess) throws Exception {
        if (ffmpegProcess == null) {
            throw new IllegalArgumentException("ffmpegProcess must not be null");
        }
        List<SilenceSegment> silences = new ArrayList<>();
        AtomicBoolean timedOut = new AtomicBoolean(false);
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);

        Thread stdoutDrainer = new Thread(() -> {
            try (var in = ffmpegProcess.getInputStream()) {
                in.transferTo(OutputStream.nullOutputStream());
            } catch (IOException ignored) {
            }
        }, "ffmpeg-silencedetect-stdout-drain");
        stdoutDrainer.setDaemon(true);
        stdoutDrainer.start();

        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ffmpeg-silencedetect-watchdog");
            t.setDaemon(true);
            return t;
        });
        watchdog.schedule(() -> {
            if (ffmpegProcess.isAlive()) {
                timedOut.set(true);
                logger.warn("FFmpeg silencedetect timed out after {} ms; terminating process", timeoutMillis);
                ffmpegProcess.destroyForcibly();
            }
        }, timeoutMillis, TimeUnit.MILLISECONDS);

        try {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(ffmpegProcess.getErrorStream()))) {
                String line;
                Double start = null;
                while ((line = reader.readLine()) != null) {
                    logger.trace("FFmpeg stderr: {}", line);

                    if (line.contains("silence_start:")) {
                        try {
                            String[] parts = line.split("silence_start:");
                            if (parts.length >= 2) {
                                start = Double.parseDouble(parts[1].trim().split("\\s+")[0]);
                                logger.debug("Detected silence_start at {}s", start);
                            }
                        } catch (NumberFormatException nfe) {
                            logger.debug("Skipping malformed silence_start line: {}", line);
                        }
                    } else if (line.contains("silence_end:")) {
                        try {
                            String[] parts = line.split("silence_end:");
                            if (parts.length >= 2) {
                                String[] sub = parts[1].trim().split("\\s+");
                                double end = Double.parseDouble(sub[0]);
                                logger.debug("Detected silence_end at {}s", end);
                                if (start != null) {
                                    silences.add(new SilenceSegment(start, end));
                                    logger.debug("Added SilenceSegment({}, {})", start, end);
                                    start = null;
                                }
                            }
                        } catch (NumberFormatException nfe) {
                            logger.debug("Skipping malformed silence_end line: {}", line);
                        }
                    }
                }
            } catch (IOException ioEx) {
                if (!timedOut.get()) {
                    throw ioEx;
                }
            }

            long remainingMillis = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
            if (!ffmpegProcess.waitFor(remainingMillis, TimeUnit.MILLISECONDS)) {
                timedOut.set(true);
                ffmpegProcess.destroyForcibly();
            }
        } finally {
            watchdog.shutdownNow();
            if (ffmpegProcess.isAlive()) {
                ffmpegProcess.destroyForcibly();
            }
        }

        if (timedOut.get()) {
            throw new TimeoutException("FFmpeg silence detection timed out after " + timeoutMillis + " ms");
        }

        int exit = ffmpegProcess.exitValue();
        logger.debug("silence-detect process exited with code {}", exit);
        return silences;
    }

    public static class SilenceSegment {
        public final double start;
        public final double end;
        public SilenceSegment(double start, double end) {
            this.start = start;
            this.end   = end;
        }
        @Override
        public String toString() {
            return String.format("Silence[%.2f→%.2f]", start, end);
        }
    }
}
