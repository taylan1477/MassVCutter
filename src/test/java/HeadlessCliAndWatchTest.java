import io.github.taylan1477.massvideocutter.cli.CliOptions;
import io.github.taylan1477.massvideocutter.cli.HeadlessCliRunner;
import io.github.taylan1477.massvideocutter.cli.WatchFolderService;
import io.github.taylan1477.massvideocutter.core.HybridAutoDetector;
import io.github.taylan1477.massvideocutter.core.HybridAutoDetector.DetectionSource;
import io.github.taylan1477.massvideocutter.core.HybridAutoDetector.StageDetector;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.export.NonDestructiveExporter;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class HeadlessCliAndWatchTest {

    @Test
    void cliOptions_parsesAllFlagsAndValidatesErrors() {
        assertFalse(CliOptions.isCliInvocation(null));
        assertFalse(CliOptions.isCliInvocation(new String[0]));
        assertTrue(CliOptions.isCliInvocation(new String[]{"--headless", "-i", "ep1.mkv"}));
        assertTrue(CliOptions.isCliInvocation(new String[]{"--watch", "downloads"}));
        assertTrue(CliOptions.isCliInvocation(new String[]{"-v"}));

        CliOptions opts = CliOptions.parse(new String[]{
                "--headless",
                "-i", "D:\\Downloads\\Anime",
                "-o=D:\\Plex\\Anime",
                "--series", "Hunter x Hunter (2011)",
                "-r",
                "--no-smart-cut",
                "--export=jellyfin-json",
                "--delete-source",
                "--settle-ms", "1500"
        });
        assertTrue(opts.headless());
        assertEquals(Path.of("D:\\Downloads\\Anime"), opts.inputPath());
        assertEquals(Path.of("D:\\Plex\\Anime"), opts.outputDir());
        assertEquals("Hunter x Hunter (2011)", opts.seriesHint());
        assertTrue(opts.recursive());
        assertEquals(Boolean.FALSE, opts.smartCutOverride());
        assertEquals(NonDestructiveExporter.ExportFormat.JELLYFIN_JSON, opts.exportFormat());
        assertTrue(opts.deleteSource());
        assertEquals(1500L, opts.settleMs());

        CliOptions edlAlias = CliOptions.parse(new String[]{"-i", "ep1.mkv", "--non-destructive-edl", "--smart-cut"});
        assertEquals(NonDestructiveExporter.ExportFormat.MPV_EDL, edlAlias.exportFormat());
        assertEquals(Boolean.TRUE, edlAlias.smartCutOverride());

        assertThrows(IllegalArgumentException.class, () -> CliOptions.parse(new String[]{"--headless"}));
        assertThrows(IllegalArgumentException.class, () -> CliOptions.parse(new String[]{"-i", "a.mkv", "-w", "dir"}));
        assertThrows(IllegalArgumentException.class, () -> CliOptions.parse(new String[]{"--unknown-flag"}));
        assertThrows(IllegalArgumentException.class, () -> CliOptions.parse(new String[]{"-i", "a.mkv", "--export", "bad"}));
        assertThrows(IllegalArgumentException.class, () -> CliOptions.parse(new String[]{"-w", "dir", "--settle-ms", "-1"}));
    }

    @Test
    void headlessRunner_batchProcessesDirectoryTrimsDeletesSourceAndSkipsGeneratedFiles(@TempDir Path tempDir) throws Exception {
        Path inputDir = tempDir.resolve("downloads");
        Path outputDir = tempDir.resolve("plex");
        Files.createDirectories(inputDir);

        Path ep1 = Files.writeString(inputDir.resolve("Hunter x Hunter - S01E001.mkv"), "dummy-video-bytes");
        Path alreadyCut = Files.writeString(inputDir.resolve("Hunter x Hunter - S01E002_cut.mkv"), "ignore-me");
        Path alreadyTrimmed = Files.writeString(inputDir.resolve("Hunter x Hunter - S01E003_trimmed.mkv"), "ignore-me");
        Files.writeString(inputDir.resolve("notes.txt"), "not-a-video");

        List<String> trimmedOutputs = new ArrayList<>();
        List<Boolean> smartCutFlags = new ArrayList<>();
        TrimFacade stubTrimFacade = new TrimFacade() {
            @Override
            public boolean trimMultiSegment(String inPath, String outPath, double totalDuration, List<SkipSegment> skipSegments, boolean smartCut) {
                trimmedOutputs.add(outPath);
                smartCutFlags.add(smartCut);
                try {
                    Path out = Path.of(outPath);
                    Files.createDirectories(out.getParent());
                    Files.writeString(out, "trimmed-output-content");
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        };

        HybridAutoDetector detector = fixedStageDetector(DetectionSource.CHAPTER,
                new VolumeAnalyzer.IntroOutroResult(0, 90, 1320, 1410, 90, 1320, 1420));

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        HeadlessCliRunner runner = new HeadlessCliRunner(
                file -> 1420.0,
                detector,
                stubTrimFacade,
                AppSettings.getInstance(),
                new PrintStream(outBuf, true, StandardCharsets.UTF_8),
                new PrintStream(errBuf, true, StandardCharsets.UTF_8)
        );

        int exitCode = runner.execute(new String[]{
                "--headless",
                "--input", inputDir.toString(),
                "--output", outputDir.toString(),
                "--smart-cut",
                "--delete-source"
        });

        assertEquals(0, exitCode);
        assertEquals(1, trimmedOutputs.size());
        assertEquals(Boolean.TRUE, smartCutFlags.get(0));
        // Separate output folder uses clean Plex-friendly filename without _trimmed suffix
        Path expectedOutput = outputDir.resolve("Hunter x Hunter - S01E001.mkv");
        assertTrue(Files.exists(expectedOutput));
        assertFalse(Files.exists(ep1), "Original file should be deleted after verified trim with --delete-source");
        assertTrue(Files.exists(alreadyCut), "Existing *_cut.mkv should be ignored");
        assertTrue(Files.exists(alreadyTrimmed), "Existing *_trimmed.mkv should be ignored");

        String stdout = outBuf.toString(StandardCharsets.UTF_8);
        assertTrue(stdout.contains("[TRIMMED]"));
        assertTrue(stdout.contains("[Chapter]"));
        assertTrue(stdout.contains("Summary: 1 processed, 0 skipped, 0 failed"));
        assertEquals("", errBuf.toString(StandardCharsets.UTF_8));
    }

    @Test
    void headlessRunner_nonDestructiveExportWritesEdlAndPreservesSource(@TempDir Path tempDir) throws Exception {
        Path video = Files.writeString(tempDir.resolve("Ghost in the Shell 50.mkv"), "4k-remux-data");
        AtomicBoolean trimCalled = new AtomicBoolean(false);
        TrimFacade stubTrimFacade = new TrimFacade() {
            @Override
            public boolean trimMultiSegment(String inPath, String outPath, double totalDuration, List<SkipSegment> skipSegments, boolean smartCut) {
                trimCalled.set(true);
                return true;
            }
        };

        HybridAutoDetector detector = fixedStageDetector(DetectionSource.AUDIO,
                new VolumeAnalyzer.IntroOutroResult(0, 90, 1300, 1400, 90, 1300, 1420));

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        HeadlessCliRunner runner = new HeadlessCliRunner(
                file -> 1420.0,
                detector,
                stubTrimFacade,
                AppSettings.getInstance(),
                new PrintStream(outBuf, true, StandardCharsets.UTF_8),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)
        );

        int exitCode = runner.execute(new String[]{
                "--headless",
                "-i", video.toString(),
                "--non-destructive-edl",
                "--delete-source"
        });

        assertEquals(0, exitCode);
        assertFalse(trimCalled.get(), "Non-destructive export must not invoke physical FFmpeg trim");
        assertTrue(Files.exists(video), "Non-destructive mode must NEVER delete source video even with --delete-source");

        Path edlPath = tempDir.resolve("Ghost in the Shell 50.edl");
        assertTrue(Files.exists(edlPath));
        String edl = Files.readString(edlPath, StandardCharsets.UTF_8);
        assertTrue(edl.startsWith("# mpv EDL v0\n"));
        assertTrue(edl.contains("90.000,1210.000"));
        assertTrue(outBuf.toString(StandardCharsets.UTF_8).contains("[EXPORTED]"));
    }

    @Test
    void headlessRunner_dryRunDetectsWithoutCuttingOrWriting(@TempDir Path tempDir) throws Exception {
        Path video = Files.writeString(tempDir.resolve("Episode01.mp4"), "video-data");
        Path outputDir = tempDir.resolve("out");
        AtomicBoolean trimCalled = new AtomicBoolean(false);

        TrimFacade stubTrimFacade = new TrimFacade() {
            @Override
            public boolean trimMultiSegment(String inPath, String outPath, double totalDuration, List<SkipSegment> skipSegments, boolean smartCut) {
                trimCalled.set(true);
                return true;
            }
        };

        HybridAutoDetector detector = fixedStageDetector(DetectionSource.SUBTITLE,
                new VolumeAnalyzer.IntroOutroResult(0, 88, 1320, 1410, 88, 1320, 1420));

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        HeadlessCliRunner runner = new HeadlessCliRunner(
                file -> 1420.0,
                detector,
                stubTrimFacade,
                AppSettings.getInstance(),
                new PrintStream(outBuf, true, StandardCharsets.UTF_8),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)
        );

        int exitCode = runner.execute(new String[]{
                "--headless",
                "-i", video.toString(),
                "-o", outputDir.toString(),
                "--dry-run"
        });

        assertEquals(0, exitCode);
        assertFalse(trimCalled.get());
        assertFalse(Files.exists(outputDir));
        String stdout = outBuf.toString(StandardCharsets.UTF_8);
        assertTrue(stdout.contains("[DRY-RUN]"));
        assertTrue(stdout.contains("[Sub]"));
    }

    @Test
    void watchFolderService_detectsCompletedVideoAfterStabilizingAndIgnoresPartials(@TempDir Path watchDir) throws Exception {
        List<String> processedNames = new CopyOnWriteArrayList<>();
        AtomicInteger callCount = new AtomicInteger(0);
        CountDownLatch processedLatch = new CountDownLatch(1);

        WatchFolderService watcher = new WatchFolderService(
                watchDir,
                file -> {
                    processedNames.add(file.getName());
                    callCount.incrementAndGet();
                    processedLatch.countDown();
                    return new HeadlessCliRunner.FileProcessResult(
                            file, HeadlessCliRunner.OutcomeStatus.TRIMMED, "[Chapter]", file.toPath(), 90.0, "ok");
                },
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)
        );

        Thread watchThread = new Thread(() -> {
            try {
                watcher.watchBlocking(50L, false, 5000L);
            } catch (Exception ignored) {
            }
        }, "test-watch-thread");
        watchThread.setDaemon(true);
        watchThread.start();

        // Allow WatchService registration to settle before writing files
        Thread.sleep(150);

        // Partial download file must be ignored completely
        Files.writeString(watchDir.resolve("Anime - S01E01.mkv.!qB"), "partial-download");
        // Completed video file should trigger processing once
        Files.writeString(watchDir.resolve("Anime - S01E01.mkv"), "completed-video-stream");

        assertTrue(processedLatch.await(6, TimeUnit.SECONDS), "Watcher should process completed .mkv within timeout");
        assertEquals(1, callCount.get());
        assertEquals(List.of("Anime - S01E01.mkv"), processedNames);

        watcher.stop();
        watchThread.join(3000);
        assertFalse(watcher.isRunning());
    }

    private static HybridAutoDetector fixedStageDetector(
            DetectionSource targetSource,
            VolumeAnalyzer.IntroOutroResult result) {
        Map<DetectionSource, StageDetector> stages = new EnumMap<>(DetectionSource.class);
        stages.put(targetSource, (f, d, s, i, o) -> Optional.of(result));
        return new HybridAutoDetector(stages);
    }
}
