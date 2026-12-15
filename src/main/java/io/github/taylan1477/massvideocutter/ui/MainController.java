package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.*;
import io.github.taylan1477.massvideocutter.core.export.NonDestructiveExporter;
import io.github.taylan1477.massvideocutter.core.metadata.AniSkipClient;
import io.github.taylan1477.massvideocutter.core.metadata.AnimeMetadataClient;
import io.github.taylan1477.massvideocutter.core.metadata.SeriesMetadata;
import io.github.taylan1477.massvideocutter.core.trimdb.MarkerUndoManager;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.model.VideoItem;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import io.github.taylan1477.massvideocutter.util.I18n;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.media.MediaView;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Slim FXML mediator coordinating specialized UI controllers and core trimming facades.
 */
public class MainController {

    @FXML private Label infoLabel;
    @FXML private ComboBox<String> statusFilterCombo;
    @FXML private ListView<VideoItem> fileListView;
    @FXML private ListView<String> inspector;
    @FXML private MenuBar menuBar;
    @FXML private MenuItem undoMenuItem;
    @FXML private MenuItem redoMenuItem;
    @FXML private MenuItem previewOutputMenuItem;
    @FXML private MenuItem nonDestructiveExportMenuItem;
    @FXML private MenuItem learnTemplateMenuItem;
    @FXML private MenuItem manageSegmentsMenuItem;
    @FXML private MenuItem fetchAniSkipMenuItem;
    @FXML private MenuItem loginMenuItem;
    @FXML private MenuItem leaderboardMenuItem;
    @FXML private Button btnProfileBadge;
    @FXML private CheckBox chkSmartCut;
    @FXML private Label smartCutInfoIcon;
    @FXML private ProgressBar progressBar;
    @FXML private SplitPane mainSplitPane;
    @FXML private StackPane videoPane;
    @FXML private MediaView mediaView;
    @FXML private ImageView framePreviewView;
    @FXML private VBox introImageBox;
    @FXML private ImageView introImage;
    @FXML private VBox outroImageBox;
    @FXML private ImageView outroImage;
    @FXML private StackPane timelineContainer;
    @FXML private Label startTimeLabel;
    @FXML private Label currentTimeLabel;
    @FXML private Label endTimeLabel;
    @FXML private Button btnPlayPause;
    @FXML private ComboBox<TrimMethod> methodComboBox;
    @FXML private Label methodHintLabel;
    @FXML private Button btnRunMethod;

    private final TrimStateStore trimStateStore = new TrimStateStore();
    private final MarkerUndoManager markerUndoManager = new MarkerUndoManager();
    private final VideoPreview videoPreview = new VideoPreview();
    private final DialogHelper dialogHelper = new DialogHelper();
    private final KeyboardShortcutManager shortcutManager = new KeyboardShortcutManager();

    private BufferedImage introReferenceImage;
    private BufferedImage outroReferenceImage;
    private ImageMatchStrategy imageMatchStrategy;

    private TimelineControl timelineControl;
    private Map<TrimMethod, TrimStrategy> strategies;
    private TrimMethod currentMethod = TrimMethod.MANUAL;
    private boolean isRestoringMarkers = false;
    private boolean suppressMethodAction = false;
    private File lastTrackedMarkerFile;
    private double lastTrackedStart;
    private double lastTrackedEnd;

    private PlaybackPreviewController previewController;
    private FileListCoordinator fileListCoordinator;
    private BatchExecutionCoordinator batchCoordinator;
    private RecipeDialogCoordinator recipeDialogCoordinator;

    @FXML
    public void initialize() {
        I18n.setLanguage(AppSettings.getInstance().getLanguage());

        TrimFacade trimFacade = new TrimFacade();
        BatchProcessFacade batchFacade = new BatchProcessFacade(trimFacade, new TaskManager());

        imageMatchStrategy = new ImageMatchStrategy(trimFacade, () -> introReferenceImage, () -> outroReferenceImage);

        strategies = Map.of(
                TrimMethod.MANUAL, new ManualTrimStrategy(trimFacade),
                TrimMethod.HYBRID_AUTO, new HybridDetectStrategy(trimFacade, () -> introReferenceImage, () -> outroReferenceImage),
                TrimMethod.AUDIO_ANALYZER, new AudioAnalyzerStrategy(trimFacade, true),
                TrimMethod.SCENE_DETECTOR, new SceneDetectStrategy(trimFacade),
                TrimMethod.SUBTITLE_DETECTOR, new SubtitleDetectStrategy(trimFacade),
                TrimMethod.CHAPTER_DETECTOR, new ChapterDetectStrategy(trimFacade),
                TrimMethod.IMAGE_MATCH, imageMatchStrategy
        );

        timelineControl = new TimelineControl();
        timelineContainer.getChildren().clear();
        timelineContainer.getChildren().add(timelineControl);

        previewController = new PlaybackPreviewController(
                mediaView,
                framePreviewView,
                timelineControl,
                startTimeLabel,
                currentTimeLabel,
                endTimeLabel,
                infoLabel,
                btnPlayPause,
                trimStateStore,
                () -> fileListView.getSelectionModel().getSelectedItem(),
                restoring -> this.isRestoringMarkers = restoring
        );

        recipeDialogCoordinator = new RecipeDialogCoordinator(
                fileListView,
                inspector,
                infoLabel,
                timelineControl,
                trimStateStore,
                previewController
        );

        if (videoPane != null) {
            mediaView.fitWidthProperty().bind(videoPane.widthProperty());
            mediaView.fitHeightProperty().bind(videoPane.heightProperty());
            framePreviewView.fitWidthProperty().bind(videoPane.widthProperty());
            framePreviewView.fitHeightProperty().bind(videoPane.heightProperty());
        }

        fileListCoordinator = new FileListCoordinator(
                fileListView,
                statusFilterCombo,
                inspector,
                infoLabel,
                startTimeLabel,
                endTimeLabel,
                timelineControl,
                trimStateStore,
                previewController,
                recipeDialogCoordinator::getLastRecipeDirectory,
                recipeDialogCoordinator::setLastRecipeDirectory
        );

        batchCoordinator = new BatchExecutionCoordinator(
                batchFacade,
                fileListView,
                inspector,
                progressBar,
                infoLabel,
                trimStateStore,
                fileListCoordinator::findVideoItem
        );
        batchCoordinator.setTelemetryConsumer(payload -> new TrimDbApiClient().sendTelemetryEventAsync(
                payload.videosTrimmed(),
                payload.secondsSaved(),
                payload.bytesSaved(),
                payload.trimMethod(),
                io.github.taylan1477.massvideocutter.util.AppVersion.CURRENT
        ));
        batchCoordinator.setAutoSubmitPromptConsumer(this::promptAutoSubmitRecipe);

        setupTimelineCallbacks();
        fileListCoordinator.initialize();
        setupMethodSelector();
        refreshAccountMenuLabel();
        if (chkSmartCut != null) {
            chkSmartCut.setSelected(AppSettings.getInstance().isSmartCutEnabled());
            chkSmartCut.setText(I18n.get("toggle.smartCut"));
        }
        if (smartCutInfoIcon != null) {
            Tooltip smartCutTip = new Tooltip(I18n.get("toggle.smartCutTooltip"));
            smartCutTip.setWrapText(true);
            smartCutTip.setMaxWidth(280);
            smartCutTip.setShowDelay(javafx.util.Duration.millis(150));
            smartCutTip.setShowDuration(javafx.util.Duration.seconds(20));
            smartCutInfoIcon.setTooltip(smartCutTip);
        }
        shortcutManager.attach(menuBar, new KeyboardShortcutManager.Actions(
                this::handlePlayPause,
                this::handleTrim,
                this::handleBatchTrim,
                this::handleSetStart,
                this::handleSetEnd,
                previewController::seekRelative,
                fileListCoordinator::removeSelectedFile,
                this::handleUndo,
                this::handleRedo
        ));
    }

    private void setupTimelineCallbacks() {
        fileListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            if (newVal != null) {
                lastTrackedMarkerFile = newVal.getFile();
                lastTrackedStart = timelineControl.getStartMarker();
                lastTrackedEnd = timelineControl.getEndMarker();
            } else {
                lastTrackedMarkerFile = null;
            }
        });

        timelineControl.setOnStartMarkerChanged(() -> {
            double time = timelineControl.getStartMarker();
            startTimeLabel.setText("START: " + PlaybackPreviewController.formatTime(time));
            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            if (isRestoringMarkers) {
                syncTrackedMarkers(selectedVi);
            } else {
                recordPreviousMarkersForUndo(selectedVi);
                fileListCoordinator.saveCurrentTrimToMemory();
                previewController.requestFramePreviewIfActive(time);
            }
        });

        timelineControl.setOnEndMarkerChanged(() -> {
            double time = timelineControl.getEndMarker();
            endTimeLabel.setText("END: " + PlaybackPreviewController.formatTime(time));
            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            if (isRestoringMarkers) {
                syncTrackedMarkers(selectedVi);
            } else {
                recordPreviousMarkersForUndo(selectedVi);
                fileListCoordinator.saveCurrentTrimToMemory();
                previewController.requestFramePreviewIfActive(time);
            }
        });

        timelineControl.setOnSeek(() -> previewController.seekFromTimeline(timelineControl.getCurrentTime()));
    }

    private void syncTrackedMarkers(VideoItem selectedVi) {
        if (selectedVi != null) {
            lastTrackedMarkerFile = selectedVi.getFile();
            lastTrackedStart = timelineControl.getStartMarker();
            lastTrackedEnd = timelineControl.getEndMarker();
        }
    }

    private void recordPreviousMarkersForUndo(VideoItem selectedVi) {
        if (selectedVi == null) {
            return;
        }
        File file = selectedVi.getFile();
        if (file.equals(lastTrackedMarkerFile)) {
            markerUndoManager.record(file, lastTrackedStart, lastTrackedEnd);
        }
        lastTrackedMarkerFile = file;
        lastTrackedStart = timelineControl.getStartMarker();
        lastTrackedEnd = timelineControl.getEndMarker();
    }

    private void setupMethodSelector() {
        if (methodComboBox != null) {
            methodComboBox.getItems().setAll(
                    TrimMethod.MANUAL,
                    TrimMethod.HYBRID_AUTO,
                    TrimMethod.CHAPTER_DETECTOR,
                    TrimMethod.AUDIO_ANALYZER,
                    TrimMethod.SCENE_DETECTOR,
                    TrimMethod.SUBTITLE_DETECTOR,
                    TrimMethod.IMAGE_MATCH
            );
            methodComboBox.setCellFactory(lv -> createMethodCell());
            methodComboBox.setButtonCell(createMethodCell());
        }
        if (btnRunMethod != null) {
            btnRunMethod.setTooltip(new Tooltip("Re-run selected detection method"));
        }
        selectMethodSilently(TrimMethod.MANUAL);
    }

    private ListCell<TrimMethod> createMethodCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(TrimMethod item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : formatMethodLabel(item));
            }
        };
    }

    private static String formatMethodLabel(TrimMethod method) {
        return switch (method) {
            case MANUAL -> "\u270B Manual";
            case HYBRID_AUTO -> "\u2728 Auto (Smart)";
            case AUDIO_ANALYZER -> "\uD83D\uDD0A Audio";
            case SCENE_DETECTOR -> "\uD83C\uDFAC Scene";
            case SUBTITLE_DETECTOR -> "\uD83D\uDCAC Subtitle";
            case CHAPTER_DETECTOR -> "\uD83D\uDCD1 Chapter";
            case IMAGE_MATCH -> "\uD83D\uDDBC Image";
        };
    }

    private void selectMethodSilently(TrimMethod method) {
        TrimMethod target = method != null ? method : TrimMethod.MANUAL;
        suppressMethodAction = true;
        try {
            currentMethod = target;
            if (methodComboBox != null) {
                methodComboBox.setValue(target);
            }
            updateUIForMethod(target);
        } finally {
            suppressMethodAction = false;
        }
    }

    private void updateUIForMethod(TrimMethod method) {
        boolean showImagePanels = (method == TrimMethod.IMAGE_MATCH);
        if (introImageBox != null) {
            introImageBox.setVisible(showImagePanels);
            introImageBox.setManaged(showImagePanels);
        } else if (introImage != null) {
            introImage.setVisible(showImagePanels);
            introImage.setManaged(showImagePanels);
        }
        if (outroImageBox != null) {
            outroImageBox.setVisible(showImagePanels);
            outroImageBox.setManaged(showImagePanels);
        } else if (outroImage != null) {
            outroImage.setVisible(showImagePanels);
            outroImage.setManaged(showImagePanels);
        }
        if (btnRunMethod != null) {
            btnRunMethod.setDisable(method == TrimMethod.MANUAL);
        }
        if (methodHintLabel != null) {
            methodHintLabel.setText(getMethodHintText(method));
        }
    }

    private static String getMethodHintText(TrimMethod method) {
        if (method == null) {
            return "";
        }
        return switch (method) {
            case MANUAL -> "Drag START/END markers on timeline";
            case HYBRID_AUTO -> "Chapter -> TrimDB -> AniSkip -> Sub -> Audio";
            case AUDIO_ANALYZER -> "Detects OP/ED from audio volume peaks";
            case SCENE_DETECTOR -> "Detects OP/ED via scene transitions";
            case SUBTITLE_DETECTOR -> "Finds OP/ED timing from subtitle tracks";
            case CHAPTER_DETECTOR -> "Instant lookup from MKV chapter markers";
            case IMAGE_MATCH -> "Matches INTRO/OUTRO reference frames";
        };
    }

    @FXML
    private void handleMethodChange() {
        if (suppressMethodAction) {
            return;
        }
        TrimMethod selected = methodComboBox != null ? methodComboBox.getValue() : TrimMethod.MANUAL;
        executeMethodSelection(selected);
    }

    @FXML
    private void handleRunMethod() {
        executeMethodSelection(currentMethod);
    }

    private void executeMethodSelection(TrimMethod selected) {
        TrimMethod method = selected != null ? selected : TrimMethod.MANUAL;
        currentMethod = method;
        updateUIForMethod(method);

        switch (method) {
            case MANUAL -> {
                // Manual mode uses timeline markers directly.
            }
            case HYBRID_AUTO -> batchCoordinator.runHybridAutoDetect(
                    introReferenceImage, outroReferenceImage, previewController::applyDetectionResult);
            case AUDIO_ANALYZER -> batchCoordinator.runAutoDetect(
                    TrimMethod.AUDIO_ANALYZER, previewController::applyDetectionResult);
            case SCENE_DETECTOR -> batchCoordinator.runAutoDetect(
                    TrimMethod.SCENE_DETECTOR, previewController::applyDetectionResult);
            case SUBTITLE_DETECTOR -> batchCoordinator.runAutoDetect(
                    TrimMethod.SUBTITLE_DETECTOR, previewController::applyDetectionResult);
            case CHAPTER_DETECTOR -> batchCoordinator.runAutoDetect(
                    TrimMethod.CHAPTER_DETECTOR, previewController::applyDetectionResult);
            case IMAGE_MATCH -> {
                if (introReferenceImage != null || outroReferenceImage != null) {
                    batchCoordinator.runImageMatchDetect(
                            imageMatchStrategy, introReferenceImage, outroReferenceImage, previewController::applyDetectionResult);
                } else {
                    double start = timelineControl.getStartMarker();
                    double end = timelineControl.getEndMarker();
                    double duration = previewController.getCurrentVideoDuration();
                    VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
                    if (selectedVi != null && duration > 0 && (start > 0 || (end > 0 && end < duration))) {
                        handleLearnTemplate();
                    } else {
                        infoLabel.setText("Click INTRO/OUTRO images to load reference frames, or set markers and use Edit -> Learn Template.");
                    }
                }
            }
        }
    }

    @FXML
    private void handleLearnTemplate() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi == null) {
            infoLabel.setText("Select a sample episode and set start/end markers first.");
            return;
        }
        double duration = previewController.getCurrentVideoDuration();
        double start = timelineControl.getStartMarker();
        double end = timelineControl.getEndMarker();
        if (duration <= 0 || (start <= 0 && (end <= 0 || end >= duration))) {
            infoLabel.setText("Adjust START or END markers on this episode before learning a template.");
            return;
        }
        currentMethod = TrimMethod.IMAGE_MATCH;
        batchCoordinator.runTemplateLearn(
                imageMatchStrategy, selectedVi, start, end, duration, previewController::applyDetectionResult);
    }

    @FXML
    private void handleManageSegments() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi == null) {
            infoLabel.setText("Select a video first to manage skip segments.");
            return;
        }
        double duration = previewController.getCurrentVideoDuration();
        if (duration <= 0) {
            infoLabel.setText("Wait until video metadata is loaded.");
            return;
        }

        File file = selectedVi.getFile();
        List<SkipSegment> working = new ArrayList<>(trimStateStore.getSkipSegments(file));
        if (working.isEmpty() && trimStateStore.contains(file)) {
            working.addAll(SegmentCalculator.fromIntroOutro(trimStateStore.get(file)));
        }

        Stage modal = new Stage();
        modal.setTitle("Skip Segments \u2014 " + selectedVi.getName());
        modal.initModality(Modality.APPLICATION_MODAL);
        if (menuBar != null && menuBar.getScene() != null) {
            modal.initOwner(menuBar.getScene().getWindow());
        }

        ListView<SkipSegment> segList = new ListView<>();
        segList.setPrefHeight(160);
        segList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(SkipSegment item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    setText(String.format(Locale.US, "[%s] %s -> %s (%.1fs)",
                            item.type().name(),
                            PlaybackPreviewController.formatTime(item.start()),
                            PlaybackPreviewController.formatTime(item.end()),
                            item.duration()));
                }
            }
        });
        segList.getItems().setAll(working);

        TextField startField = new TextField();
        startField.setPromptText("Start (mm:ss)");
        startField.setPrefWidth(105);
        TextField endField = new TextField();
        endField.setPromptText("End (mm:ss)");
        endField.setPrefWidth(105);
        ComboBox<SkipSegment.SegmentType> typeBox = new ComboBox<>();
        typeBox.getItems().setAll(SkipSegment.SegmentType.values());
        typeBox.setValue(SkipSegment.SegmentType.OP);

        String durationFormatted = PlaybackPreviewController.formatTime(duration);
        String defaultHint = "Define segments to skip (accepts mm:ss, hh:mm:ss, or seconds — e.g. 01:30 or 21:40). Duration: "
                + durationFormatted;
        Label hint = new Label(defaultHint);
        hint.setWrapText(true);
        hint.getStyleClass().add("settings-hint");

        Button addBtn = new Button("Add Segment");
        addBtn.getStyleClass().add("action-button");
        addBtn.setDefaultButton(true);
        addBtn.setOnAction(ev -> {
            double s = SegmentCalculator.parseTimestamp(startField.getText());
            double e = SegmentCalculator.parseTimestamp(endField.getText());
            if (Double.isFinite(s) && Double.isFinite(e) && s >= 0 && e > s && e <= duration) {
                segList.getItems().add(new SkipSegment(s, e, typeBox.getValue()));
                startField.clear();
                endField.clear();
                hint.setText(defaultHint);
                startField.requestFocus();
            } else {
                hint.setText("Enter valid times (mm:ss, hh:mm:ss, or seconds) within 00:00 - " + durationFormatted);
            }
        });
        startField.setOnAction(ev -> {
            if (!endField.getText().trim().isEmpty()) {
                addBtn.fire();
            } else {
                endField.requestFocus();
            }
        });
        endField.setOnAction(ev -> addBtn.fire());

        Button removeBtn = new Button("Remove");
        removeBtn.setOnAction(ev -> {
            SkipSegment sel = segList.getSelectionModel().getSelectedItem();
            if (sel != null) {
                segList.getItems().remove(sel);
            }
        });
        Button clearBtn = new Button("Clear");
        clearBtn.setOnAction(ev -> segList.getItems().clear());

        Button applyBtn = new Button("Apply & Close");
        applyBtn.getStyleClass().add("action-button");
        applyBtn.setOnAction(ev -> {
            List<SkipSegment> updated = List.copyOf(segList.getItems());
            trimStateStore.setSkipSegments(file, updated);
            timelineControl.setSkipSegments(updated);
            int keptCount = SegmentCalculator.computeKeptRanges(duration, updated).size();
            infoLabel.setText(updated.isEmpty()
                    ? "Cleared skip segments."
                    : "Saved " + updated.size() + " skip segment(s) (" + keptCount + " kept slice(s)).");
            modal.close();
        });

        HBox addRow = new HBox(8, startField, endField, typeBox, addBtn);
        HBox.setHgrow(typeBox, Priority.ALWAYS);
        HBox footer = new HBox(8, removeBtn, clearBtn, applyBtn);

        VBox layout = new VBox(10, hint, segList, addRow, footer);
        layout.setPadding(new Insets(16));
        layout.setPrefWidth(460);

        Scene scene = new Scene(layout);
        var css = getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css");
        if (css != null) {
            scene.getStylesheets().add(css.toExternalForm());
        }
        modal.setScene(scene);
        modal.showAndWait();
    }

    @FXML
    private void handleImportButtonAction() {
        var window = menuBar != null && menuBar.getScene() != null ? menuBar.getScene().getWindow() : null;
        fileListCoordinator.handleImportFiles(window);
    }

    @FXML
    private void handlePlayPause() {
        previewController.togglePlayPause();
    }

    @FXML
    private void handleForward() {
        previewController.seekRelative(10);
    }

    @FXML
    private void handleRewind() {
        previewController.seekRelative(-10);
    }

    @FXML
    private void handleSetStart() {
        double time = previewController.getCurrentPlaybackTime();
        if (time >= 0) {
            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            if (selectedVi != null) {
                markerUndoManager.record(selectedVi.getFile(), timelineControl.getStartMarker(), timelineControl.getEndMarker());
            }
            isRestoringMarkers = true;
            try {
                timelineControl.setStartMarker(time);
                startTimeLabel.setText("START: " + PlaybackPreviewController.formatTime(time));
                syncTrackedMarkers(selectedVi);
            } finally {
                isRestoringMarkers = false;
            }
            fileListCoordinator.saveCurrentTrimToMemory();
            infoLabel.setText("Start: " + PlaybackPreviewController.formatTime(time));
        }
    }

    @FXML
    private void handleSetEnd() {
        double time = previewController.getCurrentPlaybackTime();
        if (time >= 0) {
            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            if (selectedVi != null) {
                markerUndoManager.record(selectedVi.getFile(), timelineControl.getStartMarker(), timelineControl.getEndMarker());
            }
            isRestoringMarkers = true;
            try {
                timelineControl.setEndMarker(time);
                endTimeLabel.setText("END: " + PlaybackPreviewController.formatTime(time));
                syncTrackedMarkers(selectedVi);
            } finally {
                isRestoringMarkers = false;
            }
            fileListCoordinator.saveCurrentTrimToMemory();
            infoLabel.setText("End: " + PlaybackPreviewController.formatTime(time));
        }
    }

    @FXML
    private void handleUndo() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi == null) {
            return;
        }
        Optional<MarkerUndoManager.MarkerSnapshot> snap = markerUndoManager.undo(
                selectedVi.getFile(), timelineControl.getStartMarker(), timelineControl.getEndMarker());
        snap.ifPresent(s -> applyMarkerSnapshot(selectedVi, s, "Undo marker change"));
    }

    @FXML
    private void handleRedo() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi == null) {
            return;
        }
        Optional<MarkerUndoManager.MarkerSnapshot> snap = markerUndoManager.redo(
                selectedVi.getFile(), timelineControl.getStartMarker(), timelineControl.getEndMarker());
        snap.ifPresent(s -> applyMarkerSnapshot(selectedVi, s, "Redo marker change"));
    }

    private void applyMarkerSnapshot(VideoItem selectedVi, MarkerUndoManager.MarkerSnapshot snapshot, String message) {
        if (!snapshot.file().equals(selectedVi.getFile())) {
            infoLabel.setText("Undo/Redo skipped (marker belongs to " + snapshot.file().getName() + ")");
            return;
        }
        isRestoringMarkers = true;
        try {
            timelineControl.setStartMarker(snapshot.start());
            timelineControl.setEndMarker(snapshot.end());
            startTimeLabel.setText("START: " + PlaybackPreviewController.formatTime(snapshot.start()));
            endTimeLabel.setText("END: " + PlaybackPreviewController.formatTime(snapshot.end()));
            syncTrackedMarkers(selectedVi);
        } finally {
            isRestoringMarkers = false;
        }
        fileListCoordinator.saveCurrentTrimToMemory();
        infoLabel.setText(message);
    }

    @FXML
    private void handlePreviewOutput() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi == null) {
            infoLabel.setText("Select a video first to preview output.");
            return;
        }
        double start = timelineControl.getStartMarker();
        double end = timelineControl.getEndMarker();
        if (end <= start) {
            infoLabel.setText("End marker must be after start marker for output preview.");
            return;
        }
        var window = menuBar != null && menuBar.getScene() != null ? menuBar.getScene().getWindow() : null;
        videoPreview.showPreviewModal(window, selectedVi.getFile(), start, end);
    }

    @FXML
    private void handleSmartCutToggle() {
        boolean enabled = chkSmartCut != null && chkSmartCut.isSelected();
        AppSettings settings = AppSettings.getInstance();
        settings.setSmartCutEnabled(enabled);
        settings.save();
        infoLabel.setText(enabled
                ? "Smart Cut ON (frame-accurate boundary re-encode)"
                : "Smart Cut OFF (fast lossless keyframe copy)");
    }

    @FXML
    private void handleTrim() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        batchCoordinator.executeSingleTrim(
                selectedVi,
                currentMethod,
                strategies.get(currentMethod),
                timelineControl.getStartMarker(),
                timelineControl.getEndMarker(),
                previewController.getCurrentVideoDuration()
        );
    }

    @FXML
    private void handleBatchTrim() {
        batchCoordinator.executeBatchTrim(
                currentMethod,
                strategies.get(currentMethod),
                timelineControl.getStartMarker(),
                timelineControl.getEndMarker(),
                previewController.getCurrentVideoDuration()
        );
    }

    @FXML
    private void handleIntroClick() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Intro Reference Image");
        fileChooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Image Files", "*.png", "*.jpg", "*.jpeg"));
        File selectedFile = fileChooser.showOpenDialog(introImage.getScene().getWindow());
        if (selectedFile != null) {
            introImage.setImage(new Image(selectedFile.toURI().toString()));
            try {
                introReferenceImage = ImageIO.read(selectedFile);
                infoLabel.setText("Loaded intro reference: " + selectedFile.getName());
            } catch (Exception ex) {
                introReferenceImage = null;
                infoLabel.setText("Could not decode intro image: " + selectedFile.getName());
            }
        }
    }

    @FXML
    private void handleOutroClick() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Outro Reference Image");
        fileChooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Image Files", "*.png", "*.jpg", "*.jpeg"));
        File selectedFile = fileChooser.showOpenDialog(outroImage.getScene().getWindow());
        if (selectedFile != null) {
            outroImage.setImage(new Image(selectedFile.toURI().toString()));
            try {
                outroReferenceImage = ImageIO.read(selectedFile);
                infoLabel.setText("Loaded outro reference: " + selectedFile.getName());
            } catch (Exception ex) {
                outroReferenceImage = null;
                infoLabel.setText("Could not decode outro image: " + selectedFile.getName());
            }
        }
    }

    @FXML
    private void handleAbout() {
        dialogHelper.showAboutDialog();
    }

    @FXML
    private void handleSettings() {
        dialogHelper.openSettings(menuBar.getScene().getWindow());
    }

    @FXML
    private void handleBrowseTrimDb() {
        recipeDialogCoordinator.openBrowseTrimDb(menuBar.getScene().getWindow(), this::selectMethodSilently);
    }

    @FXML
    private void handleFetchAniSkip() {
        if (fileListView.getItems().isEmpty()) {
            infoLabel.setText("Add videos first!");
            return;
        }
        VideoItem refItem = fileListView.getSelectionModel().getSelectedItem();
        if (refItem == null) {
            refItem = fileListView.getItems().get(0);
        }
        String inferredSeries = AniSkipClient.inferSeriesNameFromFilename(refItem.getName());
        TextInputDialog dialog = new TextInputDialog(inferredSeries);
        dialog.setTitle("Fetch OP/ED from AniSkip");
        dialog.setHeaderText("Enter Anime Title or MyAnimeList (MAL) ID");
        dialog.setContentText("Series / MAL ID:");
        dialog.showAndWait()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .ifPresent(query -> {
                    if (query.matches("^\\d+$")) {
                        batchCoordinator.runAniSkipFetch(query, previewController::applyDetectionResult);
                        return;
                    }
                    infoLabel.setText("Searching anime matches for '" + query + "'...");
                    Thread lookupThread = new Thread(() -> {
                        List<SeriesMetadata> matches = new AnimeMetadataClient().searchBest(query, 10).stream()
                                .filter(m -> m.malId() != null && m.malId() > 0L)
                                .toList();
                        Platform.runLater(() -> {
                            if (matches.isEmpty()) {
                                infoLabel.setText("AniSkip: No anime found for '" + query + "'");
                                return;
                            }
                            if (matches.size() == 1) {
                                batchCoordinator.runAniSkipFetch(
                                        String.valueOf(matches.get(0).malId()),
                                        previewController::applyDetectionResult
                                );
                                return;
                            }
                            Map<String, SeriesMetadata> options = new LinkedHashMap<>();
                            for (SeriesMetadata m : matches) {
                                options.putIfAbsent(m.pickerLabel(), m);
                            }
                            List<String> labels = List.copyOf(options.keySet());
                            ChoiceDialog<String> picker = new ChoiceDialog<>(labels.get(0), labels);
                            picker.setTitle("Select Anime Series");
                            picker.setHeaderText("Multiple series matched '" + query + "'");
                            picker.setContentText("Version:");
                            picker.showAndWait().ifPresent(chosen -> {
                                SeriesMetadata selected = options.get(chosen);
                                if (selected != null && selected.malId() != null) {
                                    batchCoordinator.runAniSkipFetch(
                                            String.valueOf(selected.malId()),
                                            previewController::applyDetectionResult
                                    );
                                }
                            });
                        });
                    }, "aniskip-resolve-series");
                    lookupThread.setDaemon(true);
                    lookupThread.start();
                });
    }

    @FXML
    private void handleLoginDialog() {
        openProfileHub(0);
    }

    @FXML
    private void handleOpenProfileHub() {
        openProfileHub(0);
    }

    @FXML
    private void handleOpenLeaderboard() {
        openProfileHub(1);
    }

    private void openProfileHub(int initialTab) {
        try {
            var loader = new javafx.fxml.FXMLLoader(java.util.Objects.requireNonNull(
                    getClass().getResource("/io/github/taylan1477/massvideocutter/profile_hub_dialog.fxml")));
            javafx.scene.Parent root = loader.load();

            ProfileHubController controller = loader.getController();
            controller.selectInitialTab(initialTab);

            Stage hubStage = new Stage();
            hubStage.setTitle("TrimDB Community Hub");
            hubStage.initModality(Modality.APPLICATION_MODAL);
            if (menuBar != null && menuBar.getScene() != null) {
                hubStage.initOwner(menuBar.getScene().getWindow());
            }
            Scene scene = new Scene(root);
            var cssUrl = getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css");
            if (cssUrl != null) {
                scene.getStylesheets().add(cssUrl.toExternalForm());
            }
            hubStage.setScene(scene);
            hubStage.setResizable(true);
            hubStage.showAndWait();

            refreshAccountMenuLabel(controller.getLatestRank());
            if (controller.getSelectedRecipeToApply() != null) {
                recipeDialogCoordinator.applyRecipe(
                        controller.getSelectedRecipeToApply(), "Profile recipe applied", this::selectMethodSilently);
            }
        } catch (Exception ex) {
            infoLabel.setText("Error opening TrimDB Hub: " + ex.getMessage());
        }
    }

    private void refreshAccountMenuLabel() {
        refreshAccountMenuLabel(null);
    }

    private void refreshAccountMenuLabel(String knownRank) {
        AppSettings settings = AppSettings.getInstance();
        if (settings.isLoggedIn()) {
            String rawName = settings.getUserDisplayName().isBlank() ? settings.getUserEmail() : settings.getUserDisplayName();
            String safeName = rawName.isBlank() ? "Signed In" : rawName;
            if (loginMenuItem != null) {
                loginMenuItem.setText("My Profile: " + safeName);
            }
            if (btnProfileBadge != null) {
                if (knownRank != null && !knownRank.isBlank()) {
                    btnProfileBadge.setText("\u25CF " + safeName + " \u00B7 " + knownRank);
                } else {
                    btnProfileBadge.setText("\u25CF " + safeName);
                    fetchProfileRankAsync(safeName);
                }
            }
        } else {
            if (loginMenuItem != null) {
                loginMenuItem.setText("My Profile & Account...");
            }
            if (btnProfileBadge != null) {
                btnProfileBadge.setText("Sign In");
            }
        }
    }

    private void fetchProfileRankAsync(String safeName) {
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimDbApiClient.UserProfile me = client.getCurrentUser();
                if (me == null || me.id() == null) {
                    return;
                }
                TrimDbApiClient.PublicProfile profile = client.getPublicProfile(me.id());
                if (profile != null && profile.rank() != null && !profile.rank().isBlank()) {
                    String rank = profile.rank();
                    Platform.runLater(() -> {
                        if (AppSettings.getInstance().isLoggedIn() && btnProfileBadge != null) {
                            btnProfileBadge.setText("\u25CF " + safeName + " \u00B7 " + rank);
                        }
                    });
                }
            } catch (Exception ignored) {
                // Keep basic signed-in badge silently when TrimDB server is offline.
            }
        }, "trimdb-top-badge-rank");
        worker.setDaemon(true);
        worker.start();
    }

    private void promptAutoSubmitRecipe(int detectedCount) {
        AppSettings settings = AppSettings.getInstance();
        if (settings.isSuppressTrimDbPrompt()) {
            return;
        }
        boolean loggedIn = settings.isLoggedIn();
        ButtonType actionBtn = new ButtonType(
                loggedIn ? "Add to TrimDB" : "Sign In & Add to TrimDB",
                ButtonBar.ButtonData.OK_DONE);
        ButtonType cancelBtn = new ButtonType("Not Now", ButtonBar.ButtonData.CANCEL_CLOSE);

        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle(loggedIn ? "Add to TrimDB?" : "Sign In & Add to TrimDB?");
        confirm.setHeaderText(null);
        confirm.getButtonTypes().setAll(actionBtn, cancelBtn);
        if (menuBar != null && menuBar.getScene() != null) {
            confirm.initOwner(menuBar.getScene().getWindow());
        }

        String msgText = loggedIn
                ? "Detected intro/outro markers for " + detectedCount + " video(s). Would you like to add this recipe to TrimDB?"
                : "Detected intro/outro markers for " + detectedCount + " video(s). Would you like to sign in and add this recipe to TrimDB?";
        Label messageLabel = new Label(msgText);
        messageLabel.setWrapText(true);
        CheckBox dontAskAgainBox = new CheckBox("Don't ask me again");
        VBox box = new VBox(10, messageLabel, dontAskAgainBox);
        box.setPadding(new Insets(6, 4, 2, 4));
        confirm.getDialogPane().setContent(box);
        confirm.getDialogPane().setPrefWidth(420);
        var cssUrl = getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css");
        if (cssUrl != null) {
            confirm.getDialogPane().getStylesheets().add(cssUrl.toExternalForm());
        }

        Optional<ButtonType> choice = confirm.showAndWait();
        if (dontAskAgainBox.isSelected()) {
            settings.setSuppressTrimDbPrompt(true);
            settings.save();
        }
        if (choice.isPresent() && choice.get() == actionBtn) {
            if (loggedIn) {
                handleExportRecipe();
            } else {
                openProfileHub(0);
                if (AppSettings.getInstance().isLoggedIn()) {
                    handleExportRecipe();
                }
            }
        }
    }

    @FXML
    private void handleExportRecipe() {
        recipeDialogCoordinator.openExportRecipe();
    }

    @FXML
    private void handleImportRecipe() {
        recipeDialogCoordinator.openImportRecipe(this::selectMethodSilently);
    }

    @FXML
    private void handleNonDestructiveExport() {
        if (fileListView.getItems().isEmpty()) {
            infoLabel.setText("Add videos first!");
            return;
        }
        VideoItem activeItem = fileListView.getSelectionModel().getSelectedItem();
        if (activeItem == null) {
            activeItem = fileListView.getItems().get(0);
        }

        Stage stage = new Stage();
        stage.setTitle("Non-Destructive Export");
        stage.initModality(Modality.APPLICATION_MODAL);
        if (menuBar != null && menuBar.getScene() != null) {
            stage.initOwner(menuBar.getScene().getWindow());
        }

        ComboBox<NonDestructiveExporter.ExportFormat> formatBox = new ComboBox<>();
        formatBox.getItems().setAll(NonDestructiveExporter.ExportFormat.values());
        formatBox.setValue(NonDestructiveExporter.ExportFormat.MPV_EDL);
        formatBox.setMaxWidth(Double.MAX_VALUE);

        CheckBox allLoadedBox = new CheckBox("Export all loaded videos with detected/manual markers");
        allLoadedBox.setSelected(true);
        allLoadedBox.getStyleClass().add("settings-hint");

        TextField outputDirField = new TextField();
        outputDirField.setPromptText("Default: sidecar file next to each video");
        HBox.setHgrow(outputDirField, Priority.ALWAYS);

        Button browseDirBtn = new Button("Browse...");
        browseDirBtn.getStyleClass().add("action-button");
        browseDirBtn.setOnAction(ev -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("Select Sidecar Export Directory");
            File selectedDir = chooser.showDialog(stage);
            if (selectedDir != null) {
                outputDirField.setText(selectedDir.getAbsolutePath());
            }
        });
        Button clearDirBtn = new Button("Clear");
        clearDirBtn.setOnAction(ev -> outputDirField.clear());
        HBox dirRow = new HBox(8, outputDirField, browseDirBtn, clearDirBtn);

        TextArea previewArea = new TextArea();
        previewArea.setEditable(false);
        previewArea.setWrapText(false);
        previewArea.setPrefRowCount(12);
        previewArea.setStyle("-fx-font-family: 'Consolas', 'Courier New', monospace; -fx-font-size: 12px;");
        VBox.setVgrow(previewArea, Priority.ALWAYS);

        VideoItem previewSample = activeItem;
        double previewStart = timelineControl.getStartMarker();
        double previewEnd = timelineControl.getEndMarker();
        double activeDuration = previewController.getCurrentVideoDuration();

        Runnable updatePreview = () -> {
            File sampleFile = previewSample.getFile();
            VolumeAnalyzer.IntroOutroResult stored = trimStateStore.get(sampleFile);
            double sampleDur = (stored != null && stored.videoDuration > 0) ? stored.videoDuration : activeDuration;
            if (sampleDur <= 0) {
                previewArea.setText("# Play or run Auto-Detect on '" + sampleFile.getName()
                        + "' to populate duration/markers, or click Export to probe automatically.");
                return;
            }
            List<SkipSegment> skips = NonDestructiveExporter.resolveSkipSegments(
                    sampleFile, trimStateStore, previewStart, previewEnd, sampleDur);
            previewArea.setText(NonDestructiveExporter.formatContent(
                    sampleFile.getName(), sampleDur, skips, formatBox.getValue()));
        };
        formatBox.setOnAction(ev -> updatePreview.run());
        updatePreview.run();

        Label statusHint = new Label("Preview shown for: " + previewSample.getName());
        statusHint.getStyleClass().add("settings-hint");
        statusHint.setWrapText(true);

        Button exportBtn = new Button("Export");
        exportBtn.getStyleClass().add("action-button");
        Button closeBtn = new Button("Close");
        closeBtn.setOnAction(ev -> stage.close());

        List<VideoItem> snapshotItems = new ArrayList<>(fileListView.getItems());
        exportBtn.setOnAction(ev -> {
            NonDestructiveExporter.ExportFormat chosenFormat = formatBox.getValue();
            String dirText = outputDirField.getText().trim();
            Path dirOverride = dirText.isEmpty() ? null : Path.of(dirText);
            List<VideoItem> targets = allLoadedBox.isSelected() ? snapshotItems : List.of(previewSample);

            exportBtn.setDisable(true);
            statusHint.setText("Exporting " + targets.size() + " file(s)...");

            Thread worker = new Thread(() -> {
                int exportedCount = 0;
                List<String> logLines = new ArrayList<>();
                for (VideoItem item : targets) {
                    File f = item.getFile();
                    VolumeAnalyzer.IntroOutroResult stored = trimStateStore.get(f);
                    double dur = (stored != null && stored.videoDuration > 0)
                            ? stored.videoDuration
                            : (f.equals(previewSample.getFile()) && activeDuration > 0 ? activeDuration : 0.0);
                    if (dur <= 0.0) {
                        try {
                            dur = VolumeAnalyzer.getVideoDuration(f.getAbsolutePath());
                        } catch (Exception ignored) {
                            dur = 0.0;
                        }
                    }
                    if (dur <= 0.0) {
                        continue;
                    }
                    double fbStart = f.equals(previewSample.getFile()) ? previewStart : 0.0;
                    double fbEnd = f.equals(previewSample.getFile()) ? previewEnd : dur;
                    List<SkipSegment> skips = NonDestructiveExporter.resolveSkipSegments(
                            f, trimStateStore, fbStart, fbEnd, dur);
                    if (skips.isEmpty() && chosenFormat != NonDestructiveExporter.ExportFormat.MPV_EDL
                            && chosenFormat != NonDestructiveExporter.ExportFormat.MKV_CHAPTER_XML) {
                        continue;
                    }
                    try {
                        Path written = NonDestructiveExporter.exportToFile(f, dur, skips, chosenFormat, dirOverride);
                        exportedCount++;
                        logLines.add("\u2713 [Export] " + written.getFileName());
                    } catch (Exception ex) {
                        logLines.add("\u2717 [Export] " + f.getName() + " (" + ex.getMessage() + ")");
                    }
                }
                int finalCount = exportedCount;
                Platform.runLater(() -> {
                    inspector.getItems().addAll(logLines);
                    infoLabel.setText(finalCount > 0
                            ? "Exported " + finalCount + " sidecar file(s) (" + chosenFormat.extension() + ")"
                            : "No segments available to export.");
                    stage.close();
                });
            }, "non-destructive-export");
            worker.setDaemon(true);
            worker.start();
        });

        HBox footer = new HBox(8, closeBtn, exportBtn);
        footer.setStyle("-fx-alignment: center-right;");

        VBox layout = new VBox(10,
                new Label("EXPORT FORMAT"), formatBox,
                allLoadedBox,
                new Label("OUTPUT DIRECTORY (OPTIONAL)"), dirRow,
                statusHint,
                previewArea,
                footer);
        layout.setPadding(new Insets(16));

        Scene scene = new Scene(layout, 620, 480);
        var cssUrl = getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css");
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }
        stage.setScene(scene);
        stage.showAndWait();
    }

    protected BatchExecutionCoordinator getBatchCoordinator() {
        return batchCoordinator;
    }
}
