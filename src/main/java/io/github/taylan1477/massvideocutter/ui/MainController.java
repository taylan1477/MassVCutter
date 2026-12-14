package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.*;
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
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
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
    @FXML private MenuItem learnTemplateMenuItem;
    @FXML private MenuItem manageSegmentsMenuItem;
    @FXML private MenuItem fetchAniSkipMenuItem;
    @FXML private MenuItem loginMenuItem;
    @FXML private CheckBox chkSmartCut;
    @FXML private Label smartCutInfoIcon;
    @FXML private ProgressBar progressBar;
    @FXML private MediaView mediaView;
    @FXML private ImageView framePreviewView;
    @FXML private ImageView introImage;
    @FXML private ImageView outroImage;
    @FXML private StackPane timelineContainer;
    @FXML private Label startTimeLabel;
    @FXML private Label currentTimeLabel;
    @FXML private Label endTimeLabel;
    @FXML private Button btnPlayPause;
    @FXML private ToggleButton btnManual;
    @FXML private ToggleButton btnAutoDetect;
    @FXML private ToggleButton btnAudio;
    @FXML private ToggleButton btnScene;
    @FXML private ToggleButton btnSubtitle;
    @FXML private ToggleButton btnChapter;
    @FXML private ToggleButton btnImageMatch;
    @FXML private ToggleGroup methodGroup;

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
                methodGroup,
                btnAudio,
                trimStateStore,
                previewController
        );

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
                "1.0.0"
        ));
        batchCoordinator.setAutoSubmitPromptConsumer(this::promptAutoSubmitRecipe);

        setupTimelineCallbacks();
        fileListCoordinator.initialize();
        setupMethodSelector();
        refreshAccountMenuLabel();
        if (chkSmartCut != null) {
            chkSmartCut.setSelected(AppSettings.getInstance().isSmartCutEnabled());
            chkSmartCut.setText(I18n.get("toggle.smartCut"));
            Tooltip smartCutTip = new Tooltip(I18n.get("toggle.smartCutTooltip"));
            smartCutTip.setWrapText(true);
            smartCutTip.setMaxWidth(280);
            smartCutTip.setShowDelay(javafx.util.Duration.millis(150));
            smartCutTip.setShowDuration(javafx.util.Duration.seconds(20));
            chkSmartCut.setTooltip(smartCutTip);
            if (smartCutInfoIcon != null) {
                smartCutInfoIcon.setTooltip(smartCutTip);
            }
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
        btnManual.setSelected(true);
        updateUIForMethod(TrimMethod.MANUAL);
    }

    private void updateUIForMethod(TrimMethod method) {
        boolean showImagePanels = (method == TrimMethod.MANUAL
                || method == TrimMethod.SCENE_DETECTOR
                || method == TrimMethod.IMAGE_MATCH);
        introImage.setVisible(showImagePanels);
        introImage.setManaged(showImagePanels);
        outroImage.setVisible(showImagePanels);
        outroImage.setManaged(showImagePanels);
    }

    @FXML
    private void handleMethodChange() {
        if (btnManual.isSelected()) {
            currentMethod = TrimMethod.MANUAL;
        } else if (btnAutoDetect != null && btnAutoDetect.isSelected()) {
            currentMethod = TrimMethod.HYBRID_AUTO;
            batchCoordinator.runHybridAutoDetect(
                    introReferenceImage, outroReferenceImage, previewController::applyDetectionResult);
        } else if (btnAudio.isSelected()) {
            currentMethod = TrimMethod.AUDIO_ANALYZER;
            batchCoordinator.runAutoDetect(TrimMethod.AUDIO_ANALYZER, previewController::applyDetectionResult);
        } else if (btnScene.isSelected()) {
            currentMethod = TrimMethod.SCENE_DETECTOR;
            batchCoordinator.runAutoDetect(TrimMethod.SCENE_DETECTOR, previewController::applyDetectionResult);
        } else if (btnSubtitle != null && btnSubtitle.isSelected()) {
            currentMethod = TrimMethod.SUBTITLE_DETECTOR;
            batchCoordinator.runAutoDetect(TrimMethod.SUBTITLE_DETECTOR, previewController::applyDetectionResult);
        } else if (btnChapter != null && btnChapter.isSelected()) {
            currentMethod = TrimMethod.CHAPTER_DETECTOR;
            batchCoordinator.runAutoDetect(TrimMethod.CHAPTER_DETECTOR, previewController::applyDetectionResult);
        } else if (btnImageMatch != null && btnImageMatch.isSelected()) {
            currentMethod = TrimMethod.IMAGE_MATCH;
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
        updateUIForMethod(currentMethod);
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
        recipeDialogCoordinator.openBrowseTrimDb(menuBar.getScene().getWindow(), method -> this.currentMethod = method);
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
                        List<SeriesMetadata> matches = new AnimeMetadataClient().searchBest(query, 5).stream()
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
                                String epsLabel = m.episodes() != null ? m.episodes() + " eps" : "? eps";
                                String label = m.bestTitle() + " (" + epsLabel + ") [MAL #" + m.malId() + "]";
                                options.putIfAbsent(label, m);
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
        dialogHelper.openLoginDialog(menuBar.getScene().getWindow());
        refreshAccountMenuLabel();
    }

    private void refreshAccountMenuLabel() {
        if (loginMenuItem == null) {
            return;
        }
        AppSettings settings = AppSettings.getInstance();
        if (settings.isLoggedIn()) {
            String name = settings.getUserDisplayName().isBlank() ? settings.getUserEmail() : settings.getUserDisplayName();
            loginMenuItem.setText("Account: " + (name.isBlank() ? "Signed In" : name));
        } else {
            loginMenuItem.setText("Account / Sign In...");
        }
    }

    private void promptAutoSubmitRecipe(int detectedCount) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Detected intro/outro markers for " + detectedCount
                        + " video(s). Would you like to export or share this recipe to TrimDB?",
                ButtonType.YES, ButtonType.NO);
        confirm.setTitle("Share Trim Recipe?");
        confirm.setHeaderText(null);
        confirm.showAndWait().filter(btn -> btn == ButtonType.YES).ifPresent(btn -> handleExportRecipe());
    }

    @FXML
    private void handleExportRecipe() {
        recipeDialogCoordinator.openExportRecipe();
    }

    @FXML
    private void handleImportRecipe() {
        recipeDialogCoordinator.openImportRecipe(method -> this.currentMethod = method);
    }

    protected BatchExecutionCoordinator getBatchCoordinator() {
        return batchCoordinator;
    }
}
