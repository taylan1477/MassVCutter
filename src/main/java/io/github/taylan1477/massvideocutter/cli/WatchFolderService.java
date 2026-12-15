package io.github.taylan1477.massvideocutter.cli;

import io.github.taylan1477.massvideocutter.util.VideoFormats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Watches a download/staging directory via {@link WatchService}, waits for incoming video files
 * to finish writing, and delegates completed files to headless trim/export processing.
 */
public class WatchFolderService {

    private static final Logger logger = LoggerFactory.getLogger(WatchFolderService.class);
    private static final long DEFAULT_MAX_STABILIZE_WAIT_MS = 300_000L;

    private final Path watchDir;
    private final Function<File, HeadlessCliRunner.FileProcessResult> processor;
    private final PrintStream out;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Set<Path> processedFiles = ConcurrentHashMap.newKeySet();

    public WatchFolderService(
            Path watchDir,
            HeadlessCliRunner runner,
            CliOptions options,
            PrintStream out) {
        this(
                watchDir,
                file -> runner.processFile(file, options),
                out
        );
    }

    public WatchFolderService(
            Path watchDir,
            Function<File, HeadlessCliRunner.FileProcessResult> processor,
            PrintStream out) {
        this.watchDir = Objects.requireNonNull(watchDir, "watchDir must not be null").toAbsolutePath().normalize();
        this.processor = Objects.requireNonNull(processor, "processor must not be null");
        this.out = out != null ? out : System.out;
    }

    public void stop() {
        running.set(false);
    }

    public boolean isRunning() {
        return running.get();
    }

    public void watchBlocking(long settleMs, boolean processExisting) throws IOException {
        watchBlocking(settleMs, processExisting, DEFAULT_MAX_STABILIZE_WAIT_MS);
    }

    public void watchBlocking(long settleMs, boolean processExisting, long maxStabilizeWaitMs) throws IOException {
        if (!Files.isDirectory(watchDir)) {
            throw new IOException("Watch directory does not exist or is not a directory: " + watchDir);
        }

        running.set(true);
        try (WatchService watchService = FileSystems.getDefault().newWatchService()) {
            watchDir.register(
                    watchService,
                    StandardWatchEventKinds.ENTRY_CREATE,
                    StandardWatchEventKinds.ENTRY_MODIFY
            );
            out.println("[WATCH] Monitoring directory: " + watchDir + " (settleMs=" + settleMs + ")");

            if (processExisting) {
                scanDirectoryForUnseenVideos(settleMs, maxStabilizeWaitMs);
            }

            while (running.get() && !Thread.currentThread().isInterrupted()) {
                WatchKey key;
                try {
                    key = watchService.poll(200, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                }
                if (key == null) {
                    continue;
                }

                for (WatchEvent<?> event : key.pollEvents()) {
                    if (!running.get()) {
                        break;
                    }
                    WatchEvent.Kind<?> kind = event.kind();
                    if (kind == StandardWatchEventKinds.OVERFLOW) {
                        scanDirectoryForUnseenVideos(settleMs, maxStabilizeWaitMs);
                        continue;
                    }
                    Object context = event.context();
                    if (!(context instanceof Path relPath)) {
                        continue;
                    }
                    Path candidate = watchDir.resolve(relPath).toAbsolutePath().normalize();
                    tryProcessCandidate(candidate, settleMs, maxStabilizeWaitMs);
                }

                if (!key.reset()) {
                    logger.warn("WatchKey became invalid for {}; stopping watcher", watchDir);
                    break;
                }
            }
        } finally {
            running.set(false);
            out.println("[WATCH] Stopped monitoring: " + watchDir);
        }
    }

    private void scanDirectoryForUnseenVideos(long settleMs, long maxStabilizeWaitMs) {
        try (Stream<Path> stream = Files.list(watchDir)) {
            List<Path> candidates = stream
                    .filter(p -> !Files.isSymbolicLink(p) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.toAbsolutePath().normalize())
                    .filter(p -> p.startsWith(watchDir))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
            for (Path candidate : candidates) {
                if (!running.get() || Thread.currentThread().isInterrupted()) {
                    break;
                }
                tryProcessCandidate(candidate, settleMs, maxStabilizeWaitMs);
            }
        } catch (IOException ex) {
            logger.warn("Failed scanning watch directory {}: {}", watchDir, ex.getMessage());
        }
    }

    private void tryProcessCandidate(Path candidate, long settleMs, long maxStabilizeWaitMs) {
        if (candidate == null || !candidate.startsWith(watchDir) || processedFiles.contains(candidate)) {
            return;
        }
        if (Files.isSymbolicLink(candidate) || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        File file = candidate.toFile();
        if (!VideoFormats.isVideoFile(file) || HeadlessCliRunner.isGeneratedOutputFile(file)) {
            return;
        }
        if (!waitUntilFileStable(candidate, settleMs, maxStabilizeWaitMs)) {
            return;
        }
        if (!processedFiles.add(candidate)) {
            return;
        }

        try {
            HeadlessCliRunner.FileProcessResult result = processor.apply(file);
            if (result != null) {
                out.println(HeadlessCliRunner.formatResultLine(result));
            }
        } catch (Exception ex) {
            logger.error("Watch processor error for {}", file.getName(), ex);
        }
    }

    private boolean waitUntilFileStable(Path path, long settleMs, long maxWaitMs) {
        long startNanos = System.nanoTime();
        long maxWaitNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, maxWaitMs));
        long settleNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, settleMs));
        long pollMs = settleMs <= 0 ? 10L : Math.min(100L, Math.max(15L, settleMs / 3));

        long lastSize = -1L;
        long lastChangeNanos = System.nanoTime();

        while (running.get() && !Thread.currentThread().isInterrupted()) {
            if (!Files.isRegularFile(path)) {
                return false;
            }
            long size;
            try {
                size = Files.size(path);
            } catch (IOException ex) {
                size = -1L;
            }

            long now = System.nanoTime();
            if (size != lastSize) {
                lastSize = size;
                lastChangeNanos = now;
            } else if (size > 0L && (now - lastChangeNanos) >= settleNanos) {
                return true;
            }

            if (now - startNanos > maxWaitNanos) {
                logger.warn("Timed out waiting for file stability: {}", path.getFileName());
                return false;
            }

            try {
                Thread.sleep(pollMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}
