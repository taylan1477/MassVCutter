package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.BatchProcessFacade;
import io.github.taylan1477.massvideocutter.core.ChapterDetector;
import io.github.taylan1477.massvideocutter.core.HybridAutoDetector;
import io.github.taylan1477.massvideocutter.core.ImageMatchStrategy;
import io.github.taylan1477.massvideocutter.core.SceneDetector;
import io.github.taylan1477.massvideocutter.core.SegmentCalculator;
import io.github.taylan1477.massvideocutter.core.SubtitleDetector;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.TrimMethod;
import io.github.taylan1477.massvideocutter.core.TrimStrategy;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.metadata.AniSkipClient;
import io.github.taylan1477.massvideocutter.core.trimdb.EpisodeMatcher;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.ProcessState;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.model.VideoItem;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import io.github.taylan1477.massvideocutter.util.I18n;
import io.github.taylan1477.massvideocutter.util.ProgressUpdater;
import io.github.taylan1477.massvideocutter.util.TrayNotifier;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Coordinates single-file and batch auto-detection / video trimming workflows.
 */
public class BatchExecutionCoordinator {

    private static final Logger logger = LoggerFactory.getLogger(BatchExecutionCoordinator.class);

    public record TrimTelemetryPayload(int videosTrimmed, double secondsSaved, long bytesSaved, String trimMethod) {}

    private final BatchProcessFacade batchFacade;
    private final ListView<VideoItem> fileListView;
    private final ListView<String> inspector;
    private final ProgressBar progressBar;
    private final Label infoLabel;
    private final TrimStateStore stateStore;
    private final Function<File, VideoItem> itemLookup;

    private Consumer<TrimTelemetryPayload> telemetryConsumer;
    private Consumer<Integer> autoSubmitPromptConsumer;

    public BatchExecutionCoordinator(
            BatchProcessFacade batchFacade,
            ListView<VideoItem> fileListView,
            ListView<String> inspector,
            ProgressBar progressBar,
            Label infoLabel,
            TrimStateStore stateStore,
            Function<File, VideoItem> itemLookup) {
        this.batchFacade = batchFacade;
        this.fileListView = fileListView;
        this.inspector = inspector;
        this.progressBar = progressBar;
        this.infoLabel = infoLabel;
        this.stateStore = stateStore;
        this.itemLookup = itemLookup;
    }

    public void setTelemetryConsumer(Consumer<TrimTelemetryPayload> telemetryConsumer) {
        this.telemetryConsumer = telemetryConsumer;
    }

    public void setAutoSubmitPromptConsumer(Consumer<Integer> autoSubmitPromptConsumer) {
        this.autoSubmitPromptConsumer = autoSubmitPromptConsumer;
    }

    public void runAutoDetect(Consumer<VolumeAnalyzer.IntroOutroResult> onSelectedDetected) {
        runAutoDetect(TrimMethod.AUDIO_ANALYZER, onSelectedDetected);
    }

    public void runAutoDetect(TrimMethod method, Consumer<VolumeAnalyzer.IntroOutroResult> onSelectedDetected) {
        TrimMethod effectiveMethod = method != null ? method : TrimMethod.AUDIO_ANALYZER;
        List<File> files = fileListView.getItems().stream()
                .map(VideoItem::getFile)
                .collect(Collectors.toList());
        if (files.isEmpty()) {
            infoLabel.setText("Add videos first!");
            return;
        }

        infoLabel.setText("Analyzing " + files.size() + " video(s)...");
        progressBar.setProgress(0);

        Map<File, VolumeAnalyzer.IntroOutroResult> results = new ConcurrentHashMap<>();

        Task<Void> batchTask = new Task<>() {
            @Override
            protected Void call() {
                VolumeAnalyzer audioAnalyzer = new VolumeAnalyzer();
                SceneDetector sceneDetector = new SceneDetector();
                SubtitleDetector subtitleDetector = new SubtitleDetector();
                ChapterDetector chapterDetector = new ChapterDetector();

                for (int i = 0; i < files.size(); i++) {
                    File file = files.get(i);
                    final int index = i;
                    Platform.runLater(() ->
                            infoLabel.setText("Analyzing " + (index + 1) + "/" + files.size() + ": " + file.getName()));

                    try {
                        VolumeAnalyzer.IntroOutroResult result = switch (effectiveMethod) {
                            case SCENE_DETECTOR -> sceneDetector.detectIntroOutro(file.getAbsolutePath());
                            case SUBTITLE_DETECTOR -> {
                                double duration = VolumeAnalyzer.getVideoDuration(file.getAbsolutePath());
                                Optional<VolumeAnalyzer.IntroOutroResult> detected = subtitleDetector.detectIntroOutro(file, duration);
                                yield detected.orElse(null);
                            }
                            case CHAPTER_DETECTOR -> chapterDetector.detectIntroOutro(file, 0.0).orElse(null);
                            default -> audioAnalyzer.detectIntroOutro(file.getAbsolutePath());
                        };
                        if (result != null) {
                            results.put(file, result);
                            final String logEntry = String.format("\u2713 %s | Intro: 0-%ss | Outro: %s",
                                    file.getName().substring(0, Math.min(20, file.getName().length())),
                                    PlaybackPreviewController.formatTime(result.introEnd),
                                    result.outroStart > 0 ? PlaybackPreviewController.formatTime(result.outroStart) + "s" : "N/A");
                            Platform.runLater(() -> inspector.getItems().add(logEntry));
                        } else {
                            Platform.runLater(() -> inspector.getItems().add("\u2717 " + file.getName() + " - No detection"));
                        }
                    } catch (Exception e) {
                        logger.error("Failed to analyze: {} - {}", file.getName(), e.getMessage());
                        Platform.runLater(() -> inspector.getItems().add("\u2717 " + file.getName() + " - Error"));
                    }

                    final double progress = (double) (i + 1) / files.size();
                    Platform.runLater(() -> progressBar.setProgress(progress));
                }
                return null;
            }
        };

        batchTask.setOnSucceeded(e -> {
            progressBar.setProgress(1.0);
            infoLabel.setText("Analysis complete: " + results.size() + "/" + files.size() + " videos detected");
            stateStore.replaceAll(results);

            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            if (selectedVi != null && results.containsKey(selectedVi.getFile())) {
                onSelectedDetected.accept(results.get(selectedVi.getFile()));
            }
            if (!results.isEmpty() && autoSubmitPromptConsumer != null) {
                autoSubmitPromptConsumer.accept(results.size());
            }
        });

        batchTask.setOnFailed(e -> {
            progressBar.setProgress(0);
            infoLabel.setText("Analysis failed: " + batchTask.getException().getMessage());
        });

        new Thread(batchTask, "auto-detect-" + effectiveMethod.name().toLowerCase()).start();
    }

    public void runImageMatchDetect(
            ImageMatchStrategy strategy,
            BufferedImage introRef,
            BufferedImage outroRef,
            Consumer<VolumeAnalyzer.IntroOutroResult> onSelectedDetected) {
        if (strategy == null || (introRef == null && outroRef == null)) {
            infoLabel.setText("Load an INTRO or OUTRO reference image first.");
            return;
        }
        List<File> files = fileListView.getItems().stream()
                .map(VideoItem::getFile)
                .collect(Collectors.toList());
        if (files.isEmpty()) {
            infoLabel.setText("Add videos first!");
            return;
        }

        infoLabel.setText("Image matching " + files.size() + " video(s)...");
        progressBar.setProgress(0);
        Map<File, VolumeAnalyzer.IntroOutroResult> results = new ConcurrentHashMap<>();

        Task<Void> task = new Task<>() {
            @Override
            protected Void call() {
                for (int i = 0; i < files.size(); i++) {
                    File file = files.get(i);
                    final int index = i;
                    Platform.runLater(() ->
                            infoLabel.setText("Image matching " + (index + 1) + "/" + files.size() + ": " + file.getName()));
                    try {
                        double duration = VolumeAnalyzer.getVideoDuration(file.getAbsolutePath());
                        Optional<VolumeAnalyzer.IntroOutroResult> hit =
                                strategy.detectByReferenceImages(file, duration, introRef, outroRef);
                        if (hit.isPresent()) {
                            VolumeAnalyzer.IntroOutroResult r = hit.get();
                            results.put(file, r);
                            final String logEntry = String.format("\u2713 %s | Img: %ss - %ss",
                                    file.getName().substring(0, Math.min(20, file.getName().length())),
                                    PlaybackPreviewController.formatTime(r.recommendedTrimStart),
                                    PlaybackPreviewController.formatTime(r.recommendedTrimEnd));
                            Platform.runLater(() -> inspector.getItems().add(logEntry));
                        } else {
                            Platform.runLater(() -> inspector.getItems().add("\u2717 " + file.getName() + " - No image match"));
                        }
                    } catch (Exception ex) {
                        logger.error("Image matching failed for {}: {}", file.getName(), ex.getMessage());
                        Platform.runLater(() -> inspector.getItems().add("\u2717 " + file.getName() + " - Error"));
                    }
                    final double progress = (double) (i + 1) / files.size();
                    Platform.runLater(() -> progressBar.setProgress(progress));
                }
                return null;
            }
        };

        task.setOnSucceeded(e -> {
            progressBar.setProgress(1.0);
            infoLabel.setText("Image match complete: " + results.size() + "/" + files.size() + " videos matched");
            stateStore.replaceAll(results);
            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            if (selectedVi != null && results.containsKey(selectedVi.getFile())) {
                onSelectedDetected.accept(results.get(selectedVi.getFile()));
            }
            if (!results.isEmpty() && autoSubmitPromptConsumer != null) {
                autoSubmitPromptConsumer.accept(results.size());
            }
        });

        task.setOnFailed(e -> {
            progressBar.setProgress(0);
            infoLabel.setText("Image match failed: " + task.getException().getMessage());
        });

        Thread worker = new Thread(task, "image-match-detect");
        worker.setDaemon(true);
        worker.start();
    }

    public void runTemplateLearn(
            ImageMatchStrategy strategy,
            VideoItem sampleItem,
            double sampleStart,
            double sampleEnd,
            double sampleDuration,
            Consumer<VolumeAnalyzer.IntroOutroResult> onSelectedDetected) {
        if (strategy == null || sampleItem == null) {
            return;
        }
        List<File> files = fileListView.getItems().stream()
                .map(VideoItem::getFile)
                .collect(Collectors.toList());
        if (files.isEmpty()) {
            infoLabel.setText("Add videos first!");
            return;
        }

        infoLabel.setText("Learning template from " + sampleItem.getName() + "...");
        progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);

        Task<Map<File, VolumeAnalyzer.IntroOutroResult>> task = new Task<>() {
            @Override
            protected Map<File, VolumeAnalyzer.IntroOutroResult> call() {
                double resolvedSampleDuration = sampleDuration > 0
                        ? sampleDuration
                        : safeVideoDuration(sampleItem.getFile());
                return strategy.learnAndApplyTemplate(
                        sampleItem.getFile(),
                        resolvedSampleDuration,
                        sampleStart,
                        sampleEnd,
                        files,
                        BatchExecutionCoordinator::safeVideoDuration
                );
            }
        };

        task.setOnSucceeded(e -> {
            progressBar.setProgress(1.0);
            Map<File, VolumeAnalyzer.IntroOutroResult> results = task.getValue();
            if (results != null && !results.isEmpty()) {
                stateStore.replaceAll(results);
                results.forEach((f, r) -> inspector.getItems().add(String.format("\u2713 %s | Template: %ss - %ss",
                        f.getName().substring(0, Math.min(20, f.getName().length())),
                        PlaybackPreviewController.formatTime(r.recommendedTrimStart),
                        PlaybackPreviewController.formatTime(r.recommendedTrimEnd))));
                infoLabel.setText("Template applied to " + results.size() + " episode(s).");
                VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
                if (selectedVi != null && results.containsKey(selectedVi.getFile())) {
                    onSelectedDetected.accept(results.get(selectedVi.getFile()));
                }
            } else {
                infoLabel.setText("Could not project template to loaded videos.");
            }
        });

        task.setOnFailed(e -> {
            progressBar.setProgress(0);
            infoLabel.setText("Template learning failed: " + task.getException().getMessage());
        });

        Thread worker = new Thread(task, "template-learn-batch");
        worker.setDaemon(true);
        worker.start();
    }

    public void runAniSkipFetch(
            String seriesOrMalId,
            Consumer<VolumeAnalyzer.IntroOutroResult> onSelectedDetected) {
        if (seriesOrMalId == null || seriesOrMalId.isBlank()) {
            infoLabel.setText("Enter an anime title or MAL ID for AniSkip.");
            return;
        }
        List<File> files = fileListView.getItems().stream()
                .map(VideoItem::getFile)
                .collect(Collectors.toList());
        if (files.isEmpty()) {
            infoLabel.setText("Add videos first!");
            return;
        }

        String trimmedQuery = seriesOrMalId.trim();
        infoLabel.setText("Resolving AniSkip times for '" + trimmedQuery + "'...");
        progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);

        Map<File, VolumeAnalyzer.IntroOutroResult> results = new ConcurrentHashMap<>();
        AniSkipClient aniSkipClient = new AniSkipClient();

        Task<Long> task = new Task<>() {
            @Override
            protected Long call() {
                Optional<Long> malIdOpt = aniSkipClient.resolveMalIdCached(trimmedQuery);
                if (malIdOpt.isEmpty()) {
                    return null;
                }
                long malId = malIdOpt.get();
                String matchLabel = trimmedQuery.matches("^\\d+$") ? "" : trimmedQuery;

                for (int i = 0; i < files.size(); i++) {
                    File file = files.get(i);
                    final int index = i;
                    Platform.runLater(() ->
                            infoLabel.setText("AniSkip (" + (index + 1) + "/" + files.size() + "): " + file.getName()));

                    int episode = EpisodeMatcher.extractEpisodeNumber(file.getName(), matchLabel);
                    if (episode <= 0) {
                        Platform.runLater(() -> inspector.getItems().add("\u2717 " + file.getName() + " | [AniSkip] Episode # not found"));
                    } else {
                        double duration = safeVideoDuration(file);
                        List<AniSkipClient.SkipInterval> intervals = aniSkipClient.fetchSkipTimes(malId, episode, duration);
                        Optional<VolumeAnalyzer.IntroOutroResult> converted = AniSkipClient.toIntroOutroResult(intervals, duration);
                        if (converted.isPresent()) {
                            VolumeAnalyzer.IntroOutroResult r = converted.get();
                            results.put(file, r);
                            final String logEntry = String.format("\u2713 %s | [AniSkip] Ep %d | %ss - %ss",
                                    file.getName().substring(0, Math.min(20, file.getName().length())),
                                    episode,
                                    PlaybackPreviewController.formatTime(r.recommendedTrimStart),
                                    PlaybackPreviewController.formatTime(r.recommendedTrimEnd));
                            Platform.runLater(() -> inspector.getItems().add(logEntry));
                        } else {
                            Platform.runLater(() -> inspector.getItems().add("\u2717 " + file.getName() + " | [AniSkip] No data for Ep " + episode));
                        }
                    }

                    final double progress = (double) (i + 1) / files.size();
                    Platform.runLater(() -> progressBar.setProgress(progress));
                }
                return malId;
            }
        };

        task.setOnSucceeded(e -> {
            progressBar.setProgress(1.0);
            Long resolvedMalId = task.getValue();
            if (resolvedMalId == null) {
                infoLabel.setText("AniSkip: Could not resolve MAL ID for '" + trimmedQuery + "'");
                return;
            }
            infoLabel.setText("AniSkip complete (MAL #" + resolvedMalId + "): " + results.size() + "/" + files.size() + " episode(s) matched");
            if (!results.isEmpty()) {
                stateStore.replaceAll(results);
                VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
                if (selectedVi != null && results.containsKey(selectedVi.getFile())) {
                    onSelectedDetected.accept(results.get(selectedVi.getFile()));
                }
                if (autoSubmitPromptConsumer != null) {
                    autoSubmitPromptConsumer.accept(results.size());
                }
            }
        });

        task.setOnFailed(e -> {
            progressBar.setProgress(0);
            infoLabel.setText("AniSkip fetch failed: " + task.getException().getMessage());
        });

        Thread worker = new Thread(task, "aniskip-fetch");
        worker.setDaemon(true);
        worker.start();
    }

    public void runHybridAutoDetect(
            BufferedImage introRef,
            BufferedImage outroRef,
            Consumer<VolumeAnalyzer.IntroOutroResult> onSelectedDetected) {
        List<File> files = fileListView.getItems().stream()
                .map(VideoItem::getFile)
                .collect(Collectors.toList());
        if (files.isEmpty()) {
            infoLabel.setText("Add videos first!");
            return;
        }

        infoLabel.setText("Hybrid Auto-Detect running on " + files.size() + " video(s)...");
        progressBar.setProgress(0);

        Map<File, VolumeAnalyzer.IntroOutroResult> results = new ConcurrentHashMap<>();
        HybridAutoDetector detector = new HybridAutoDetector();

        Task<Void> task = new Task<>() {
            @Override
            protected Void call() {
                for (int i = 0; i < files.size(); i++) {
                    File file = files.get(i);
                    final int index = i;
                    Platform.runLater(() ->
                            infoLabel.setText("Auto-Detect (" + (index + 1) + "/" + files.size() + "): " + file.getName()));

                    double duration = safeVideoDuration(file);
                    Optional<HybridAutoDetector.DetectionOutcome> hit =
                            detector.detect(file, duration, null, introRef, outroRef);
                    if (hit.isPresent()) {
                        HybridAutoDetector.DetectionOutcome outcome = hit.get();
                        VolumeAnalyzer.IntroOutroResult r = outcome.result();
                        results.put(file, r);
                        final String logEntry = String.format("\u2713 %s | %s %ss - %ss",
                                file.getName().substring(0, Math.min(20, file.getName().length())),
                                outcome.source().badge(),
                                PlaybackPreviewController.formatTime(r.recommendedTrimStart),
                                PlaybackPreviewController.formatTime(r.recommendedTrimEnd));
                        Platform.runLater(() -> inspector.getItems().add(logEntry));
                    } else {
                        Platform.runLater(() -> inspector.getItems().add("\u2717 " + file.getName() + " | [Auto] No match"));
                    }

                    final double progress = (double) (i + 1) / files.size();
                    Platform.runLater(() -> progressBar.setProgress(progress));
                }
                return null;
            }
        };

        task.setOnSucceeded(e -> {
            progressBar.setProgress(1.0);
            infoLabel.setText("Hybrid Auto-Detect complete: " + results.size() + "/" + files.size() + " videos detected");
            if (!results.isEmpty()) {
                stateStore.replaceAll(results);
                VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
                if (selectedVi != null && results.containsKey(selectedVi.getFile())) {
                    onSelectedDetected.accept(results.get(selectedVi.getFile()));
                }
                if (autoSubmitPromptConsumer != null) {
                    autoSubmitPromptConsumer.accept(results.size());
                }
            }
        });

        task.setOnFailed(e -> {
            progressBar.setProgress(0);
            infoLabel.setText("Hybrid Auto-Detect failed: " + task.getException().getMessage());
        });

        Thread worker = new Thread(task, "hybrid-auto-detect");
        worker.setDaemon(true);
        worker.start();
    }

    private static double safeVideoDuration(File file) {
        if (file == null) {
            return -1.0;
        }
        try {
            return VolumeAnalyzer.getVideoDuration(file.getAbsolutePath());
        } catch (Exception e) {
            logger.debug("Could not probe video duration for {}: {}", file.getName(), e.getMessage());
            return -1.0;
        }
    }

    public void executeSingleTrim(
            VideoItem selectedVi,
            TrimMethod currentMethod,
            TrimStrategy strategy,
            double start,
            double end,
            double totalDuration) {
        if (selectedVi == null) {
            infoLabel.setText("Select a video first!");
            return;
        }
        if (strategy == null) {
            infoLabel.setText("Method not implemented yet");
            return;
        }

        File file = selectedVi.getFile();
        String input = file.getAbsolutePath();
        String output = AppSettings.getInstance().getOutputPath(input);

        boolean smartCut = AppSettings.getInstance().isSmartCutEnabled();
        progressBar.setProgress(-1);
        infoLabel.setText(smartCut ? "Smart Cut processing..." : "Processing...");
        selectedVi.setState(ProcessState.PROCESSING);
        fileListView.refresh();

        Task<Boolean> task = new Task<>() {
            @Override
            protected Boolean call() {
                List<SkipSegment> skips = stateStore.getSkipSegments(file);
                double effectiveDuration = totalDuration > 0 ? totalDuration : safeVideoDuration(file);
                if (!skips.isEmpty() && effectiveDuration > 0
                        && SegmentCalculator.computeKeptRanges(effectiveDuration, skips).size() >= 2) {
                    return new TrimFacade().trimMultiSegment(input, output, effectiveDuration, skips);
                }
                return strategy.trim(input, output, start, end);
            }
        };

        progressBar.progressProperty().bind(task.progressProperty());

        task.setOnSucceeded(e -> {
            progressBar.progressProperty().unbind();
            progressBar.setProgress(1);
            if (Boolean.TRUE.equals(task.getValue())) {
                selectedVi.setState(ProcessState.SUCCESS);
                selectedVi.setSelected(false);
                infoLabel.setText(smartCut ? "Smart Cut successful!" : "Trim successful!");
                if (smartCut) {
                    inspector.getItems().add("\u2713 " + file.getName() + " | [Smart Cut]");
                }
                List<SkipSegment> skips = stateStore.getSkipSegments(file);
                double effectiveDuration = totalDuration > 0 ? totalDuration : safeVideoDuration(file);
                double savedSec = (!skips.isEmpty() && effectiveDuration > 0
                        && SegmentCalculator.computeKeptRanges(effectiveDuration, skips).size() >= 2)
                        ? SegmentCalculator.totalSkippedSeconds(effectiveDuration, skips)
                        : estimateSecondsSaved(file, start, end, totalDuration);
                emitTelemetry(1, savedSec, currentMethod);
            } else {
                selectedVi.setState(ProcessState.ERROR);
                selectedVi.setErrorMessage("Trim returned false");
                infoLabel.setText("Trim failed.");
            }
            fileListView.refresh();
        });

        task.setOnFailed(e -> {
            progressBar.progressProperty().unbind();
            progressBar.setProgress(0);
            selectedVi.setState(ProcessState.ERROR);
            selectedVi.setErrorMessage(task.getException().getMessage());
            fileListView.refresh();
            infoLabel.setText("ERROR: " + task.getException().getMessage());
        });

        new Thread(task, "single-trim-worker").start();
    }

    public void executeBatchTrim(
            TrimMethod currentMethod,
            TrimStrategy strategy,
            double start,
            double end,
            double activeDuration) {
        List<VideoItem> targetItems = fileListView.getItems().stream()
                .filter(VideoItem::isSelected)
                .collect(Collectors.toList());

        if (targetItems.isEmpty()) {
            targetItems = new ArrayList<>(fileListView.getItems());
        }

        List<File> files = targetItems.stream().map(VideoItem::getFile).collect(Collectors.toList());
        if (files.isEmpty()) {
            infoLabel.setText("Add files first!");
            return;
        }
        if (strategy == null) {
            infoLabel.setText("Method not implemented yet");
            return;
        }

        targetItems.forEach(vi -> vi.setState(ProcessState.PROCESSING));
        fileListView.refresh();

        progressBar.setProgress(0);
        inspector.getItems().clear();

        AtomicInteger completedCount = new AtomicInteger(0);
        double perFileSaved = estimateSecondsSaved(files.get(0), start, end, activeDuration);

        ProgressUpdater updater = new ProgressUpdater(files.size(), (progress, file) ->
                Platform.runLater(() -> {
                    int done = completedCount.incrementAndGet();
                    double uiProgress = (double) done / files.size();
                    progressBar.setProgress(uiProgress);
                    VideoItem vi = itemLookup.apply(file);
                    if (vi != null) {
                        vi.setState(ProcessState.SUCCESS);
                        vi.setSelected(false);
                    }
                    inspector.getItems().add(file.getName() + " -> done \u2713");
                    if (done >= files.size()) {
                        infoLabel.setText(AppSettings.getInstance().isSmartCutEnabled()
                                ? "Smart Cut batch complete!"
                                : "Batch trim complete!");
                        emitTelemetry(done, perFileSaved * done, currentMethod);
                        TrayNotifier.notifyInfo(I18n.get("tray.batchCompleteTitle"), I18n.get("tray.batchCompleteBody"));
                    }
                    fileListView.refresh();
                }));

        batchFacade.processAll(files, start, end, updater);
    }

    private double estimateSecondsSaved(File file, double start, double end, double fallbackDuration) {
        VolumeAnalyzer.IntroOutroResult stored = stateStore.get(file);
        double duration = (stored != null && stored.videoDuration > 0) ? stored.videoDuration : fallbackDuration;
        if (duration <= 0 || end <= start) {
            return Math.max(0.0, start);
        }
        return Math.max(0.0, duration - (end - start));
    }

    private void emitTelemetry(int videosTrimmed, double secondsSaved, TrimMethod method) {
        if (telemetryConsumer != null && videosTrimmed > 0) {
            telemetryConsumer.accept(new TrimTelemetryPayload(
                    videosTrimmed,
                    secondsSaved,
                    0L,
                    method != null ? method.name() : "UNKNOWN"
            ));
        }
    }
}
