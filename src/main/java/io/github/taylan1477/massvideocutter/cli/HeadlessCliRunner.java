package io.github.taylan1477.massvideocutter.cli;

import io.github.taylan1477.massvideocutter.core.HybridAutoDetector;
import io.github.taylan1477.massvideocutter.core.SegmentCalculator;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.export.NonDestructiveExporter;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import io.github.taylan1477.massvideocutter.util.AppVersion;
import io.github.taylan1477.massvideocutter.util.VideoFormats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Headless automation entry runner executing Hybrid Auto-Detection and Smart Cut /
 * Non-Destructive Export without initializing the JavaFX toolkit.
 */
public class HeadlessCliRunner {

    public static final String APP_VERSION = AppVersion.CURRENT;
    private static final Logger logger = LoggerFactory.getLogger(HeadlessCliRunner.class);
    private static final Pattern GENERATED_SUFFIX_PATTERN = Pattern.compile(".*_(cut|trimmed)(_\\d+)?$");

    @FunctionalInterface
    public interface DurationProber {
        double probeDuration(File file) throws Exception;
    }

    public enum OutcomeStatus {
        TRIMMED("TRIMMED"),
        EXPORTED("EXPORTED"),
        DRY_RUN("DRY-RUN"),
        SKIPPED("SKIPPED"),
        FAILED("FAILED");

        private final String label;

        OutcomeStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record FileProcessResult(
            File inputFile,
            OutcomeStatus status,
            String detectionSource,
            Path outputPath,
            double savedSeconds,
            String message
    ) {}

    private final DurationProber durationProber;
    private final HybridAutoDetector hybridAutoDetector;
    private final TrimFacade trimFacade;
    private final AppSettings appSettings;
    private final PrintStream out;
    private final PrintStream err;

    public HeadlessCliRunner() {
        this(
                file -> VolumeAnalyzer.getVideoDuration(file.getAbsolutePath()),
                new HybridAutoDetector(),
                new TrimFacade(),
                AppSettings.getInstance(),
                System.out,
                System.err
        );
    }

    public HeadlessCliRunner(
            DurationProber durationProber,
            HybridAutoDetector hybridAutoDetector,
            TrimFacade trimFacade,
            AppSettings appSettings,
            PrintStream out,
            PrintStream err) {
        this.durationProber = Objects.requireNonNull(durationProber, "durationProber must not be null");
        this.hybridAutoDetector = Objects.requireNonNull(hybridAutoDetector, "hybridAutoDetector must not be null");
        this.trimFacade = Objects.requireNonNull(trimFacade, "trimFacade must not be null");
        this.appSettings = Objects.requireNonNull(appSettings, "appSettings must not be null");
        this.out = out != null ? out : System.out;
        this.err = err != null ? err : System.err;
    }

    public int execute(String[] args) {
        CliOptions options;
        try {
            options = CliOptions.parse(args);
        } catch (IllegalArgumentException ex) {
            err.println("Argument error: " + ex.getMessage());
            err.println("Run with --help for usage.");
            return 2;
        }

        if (options.help()) {
            out.print(CliOptions.usageText());
            return 0;
        }
        if (options.version()) {
            out.println("MassVideoCutter v" + APP_VERSION);
            return 0;
        }

        if (options.watchDir() != null) {
            return runWatchMode(options);
        }
        return runBatchMode(options);
    }

    private int runWatchMode(CliOptions options) {
        Path watchDir = options.watchDir().toAbsolutePath().normalize();
        if (!Files.isDirectory(watchDir)) {
            err.println("Watch directory does not exist: " + watchDir);
            return 1;
        }

        WatchFolderService watcher = new WatchFolderService(watchDir, this, options, out);
        Thread shutdownHook = new Thread(watcher::stop, "watch-shutdown-hook");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
        try {
            watcher.watchBlocking(options.settleMs(), options.processExisting());
            return 0;
        } catch (IOException ex) {
            logger.error("Watch mode failed on {}", watchDir, ex);
            err.println("Watch error: " + ex.getMessage());
            return 1;
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
                // JVM is already shutting down
            }
        }
    }

    private int runBatchMode(CliOptions options) {
        Path input = options.inputPath();
        if (input == null || !Files.exists(input)) {
            err.println("Input path does not exist: " + input);
            return 1;
        }

        List<File> files;
        try {
            files = collectVideoFiles(input, options.recursive());
        } catch (IOException ex) {
            err.println("Failed scanning input path '" + input + "': " + ex.getMessage());
            return 1;
        }

        if (files.isEmpty()) {
            err.println("No supported video files found at: " + input);
            return 1;
        }

        int processed = 0;
        int skipped = 0;
        int failed = 0;
        double totalSavedSeconds = 0.0;

        for (File file : files) {
            FileProcessResult result = processFile(file, options);
            out.println(formatResultLine(result));
            switch (result.status()) {
                case TRIMMED, EXPORTED, DRY_RUN -> {
                    processed++;
                    totalSavedSeconds += Math.max(0.0, result.savedSeconds());
                }
                case SKIPPED -> skipped++;
                case FAILED -> failed++;
            }
        }

        out.printf(Locale.US, "Summary: %d processed, %d skipped, %d failed (saved %.1fs total)%n",
                processed, skipped, failed, totalSavedSeconds);
        return failed > 0 ? 1 : 0;
    }

    public FileProcessResult processFile(File videoFile, CliOptions options) {
        if (videoFile == null || !VideoFormats.isVideoFile(videoFile)) {
            return new FileProcessResult(videoFile, OutcomeStatus.FAILED, "", null, 0.0, "Unsupported or missing file");
        }

        double duration;
        try {
            duration = durationProber.probeDuration(videoFile);
        } catch (Exception ex) {
            logger.warn("Duration probe failed for {}: {}", videoFile.getName(), ex.getMessage());
            return new FileProcessResult(videoFile, OutcomeStatus.FAILED, "", null, 0.0,
                    "Duration probe failed: " + ex.getMessage());
        }
        if (!Double.isFinite(duration) || duration <= 0.0) {
            return new FileProcessResult(videoFile, OutcomeStatus.FAILED, "", null, 0.0, "Invalid video duration");
        }

        Optional<HybridAutoDetector.DetectionOutcome> outcomeOpt =
                hybridAutoDetector.detect(videoFile, duration, options.seriesHint(), null, null);
        if (outcomeOpt.isEmpty()) {
            return new FileProcessResult(videoFile, OutcomeStatus.SKIPPED, "", null, 0.0, "No OP/ED detected");
        }

        HybridAutoDetector.DetectionOutcome outcome = outcomeOpt.get();
        String badge = outcome.source() != null ? outcome.source().badge() : "[Auto]";
        List<SkipSegment> skipSegments = resolveSkipSegments(outcome.result(), duration);
        if (skipSegments.isEmpty()) {
            return new FileProcessResult(videoFile, OutcomeStatus.SKIPPED, badge, null, 0.0, "No skippable segments");
        }

        double savedSec = SegmentCalculator.totalSkippedSeconds(duration, skipSegments);
        if (options.dryRun()) {
            return new FileProcessResult(videoFile, OutcomeStatus.DRY_RUN, badge, null, savedSec,
                    String.format(Locale.US, "%d segment(s), %.1fs skippable", skipSegments.size(), savedSec));
        }

        if (options.exportFormat() != null) {
            try {
                Path sidecarPath = NonDestructiveExporter.exportToFile(
                        videoFile, duration, skipSegments, options.exportFormat(), options.outputDir());
                return new FileProcessResult(videoFile, OutcomeStatus.EXPORTED, badge, sidecarPath, savedSec,
                        "Exported " + options.exportFormat().name());
            } catch (IOException ex) {
                logger.error("Non-destructive export failed for {}", videoFile.getName(), ex);
                return new FileProcessResult(videoFile, OutcomeStatus.FAILED, badge, null, 0.0,
                        "Export failed: " + ex.getMessage());
            }
        }

        Path outputPath;
        try {
            outputPath = resolveTrimOutputPath(videoFile, options.outputDir());
        } catch (IOException ex) {
            return new FileProcessResult(videoFile, OutcomeStatus.FAILED, badge, null, 0.0,
                    "Output path error: " + ex.getMessage());
        }

        boolean useSmartCut = options.smartCutOverride() != null
                ? options.smartCutOverride()
                : appSettings.isSmartCutEnabled();

        boolean ok = trimFacade.trimMultiSegment(
                videoFile.getAbsolutePath(), outputPath.toString(), duration, skipSegments, useSmartCut);
        if (!ok) {
            return new FileProcessResult(videoFile, OutcomeStatus.FAILED, badge, outputPath, 0.0,
                    "FFmpeg trim failed");
        }

        if (options.deleteSource()) {
            deleteSourceIfVerified(videoFile.toPath(), outputPath);
        }

        return new FileProcessResult(videoFile, OutcomeStatus.TRIMMED, badge, outputPath, savedSec,
                useSmartCut ? "Smart Cut" : "Stream Copy");
    }

    static List<File> collectVideoFiles(Path inputPath, boolean recursive) throws IOException {
        if (Files.isSymbolicLink(inputPath)) {
            return List.of();
        }
        if (Files.isRegularFile(inputPath, LinkOption.NOFOLLOW_LINKS)) {
            File file = inputPath.toFile();
            return VideoFormats.isVideoFile(file) ? List.of(file) : List.of();
        }
        int maxDepth = recursive ? Integer.MAX_VALUE : 1;
        List<File> collected = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(inputPath, maxDepth)) {
            walk.filter(p -> !Files.isSymbolicLink(p) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(Path::toFile)
                    .filter(VideoFormats::isVideoFile)
                    .filter(file -> !isGeneratedOutputFile(file))
                    .sorted(Comparator.comparing(File::getAbsolutePath))
                    .forEach(collected::add);
        }
        return collected;
    }

    public static boolean isGeneratedOutputFile(File file) {
        if (file == null) {
            return false;
        }
        String stem = VideoFormats.stripVideoExtension(file.getName()).toLowerCase(Locale.ROOT);
        return GENERATED_SUFFIX_PATTERN.matcher(stem).matches();
    }

    static List<SkipSegment> resolveSkipSegments(VolumeAnalyzer.IntroOutroResult result, double duration) {
        List<SkipSegment> derived = SegmentCalculator.fromIntroOutro(result);
        if (!derived.isEmpty()) {
            return derived;
        }
        if (result == null || !Double.isFinite(duration) || duration <= 0.0) {
            return List.of();
        }
        List<SkipSegment> fallback = new ArrayList<>();
        double start = Math.max(0.0, result.recommendedTrimStart);
        double end = result.recommendedTrimEnd > 0.0 ? Math.min(duration, result.recommendedTrimEnd) : duration;
        if (start > SegmentCalculator.MERGE_GAP_SEC) {
            fallback.add(new SkipSegment(0.0, start, SkipSegment.SegmentType.OP));
        }
        if (end > start && (duration - end) > SegmentCalculator.MERGE_GAP_SEC) {
            fallback.add(new SkipSegment(end, duration, SkipSegment.SegmentType.ED));
        }
        return List.copyOf(fallback);
    }

    private Path resolveTrimOutputPath(File inputFile, Path outputDirOverride) throws IOException {
        if (outputDirOverride == null) {
            return Path.of(appSettings.getOutputPath(inputFile.getAbsolutePath())).toAbsolutePath().normalize();
        }

        Path targetDir = outputDirOverride.toAbsolutePath().normalize();
        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }

        Path sourceParent = inputFile.getParentFile() != null
                ? inputFile.getParentFile().toPath().toAbsolutePath().normalize()
                : null;
        boolean sameDir = targetDir.equals(sourceParent);

        String name = inputFile.getName();
        int dotIdx = name.lastIndexOf('.');
        String stem = dotIdx > 0 ? name.substring(0, dotIdx) : name;
        String ext = dotIdx > 0 ? name.substring(dotIdx) : ".mp4";

        String baseName = sameDir ? stem + "_trimmed" : stem;
        Path candidate = targetDir.resolve(baseName + ext);
        int counter = 1;
        while (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            candidate = targetDir.resolve(baseName + "_" + counter + ext);
            counter++;
        }
        return candidate;
    }

    private void deleteSourceIfVerified(Path source, Path output) {
        try {
            Path normSrc = source.toAbsolutePath().normalize();
            Path normOut = output.toAbsolutePath().normalize();
            if (!Files.exists(normOut, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(normOut)) {
                return;
            }
            if (Files.exists(normSrc, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(normSrc, normOut)) {
                return;
            }
            if (Files.size(normOut) <= 0L) {
                return;
            }
            double outDuration = durationProber.probeDuration(normOut.toFile());
            if (!Double.isFinite(outDuration) || outDuration <= 0.0) {
                logger.warn("Refusing --delete-source: trimmed output failed duration verification: {}", normOut);
                return;
            }
            Files.deleteIfExists(normSrc);
        } catch (Exception ex) {
            logger.warn("Failed deleting source file {} after trim: {}", source, ex.getMessage());
        }
    }

    public static String formatResultLine(FileProcessResult result) {
        if (result == null) {
            return "";
        }
        String fileName = result.inputFile() != null ? result.inputFile().getName() : "<unknown>";
        String badge = (result.detectionSource() != null && !result.detectionSource().isBlank())
                ? " " + result.detectionSource() : "";
        String outPart = result.outputPath() != null ? " -> " + result.outputPath().getFileName() : "";
        String savedPart = result.savedSeconds() > 0.0
                ? String.format(Locale.US, " (saved %.1fs)", result.savedSeconds()) : "";
        String msgPart = (result.message() != null && !result.message().isBlank())
                ? " - " + result.message() : "";
        return String.format(Locale.US, "[%s]%s %s%s%s%s",
                result.status().label(), badge, fileName, outPart, savedPart, msgPart);
    }
}
