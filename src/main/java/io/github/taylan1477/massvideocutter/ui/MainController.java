package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.*;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.VideoItem;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.media.MediaView;
import javafx.stage.FileChooser;

import java.io.File;
import java.util.Map;

/**
 * Slim FXML mediator coordinating specialized UI controllers and core trimming facades.
 */
public class MainController {

    @FXML private Label infoLabel;
    @FXML private ListView<VideoItem> fileListView;
    @FXML private ListView<String> inspector;
    @FXML private MenuBar menuBar;
    @FXML private MenuItem loginMenuItem;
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
    @FXML private ToggleButton btnAudio;
    @FXML private ToggleButton btnScene;
    @FXML private ToggleGroup methodGroup;

    private final TrimStateStore trimStateStore = new TrimStateStore();
    private final DialogHelper dialogHelper = new DialogHelper();
    private final KeyboardShortcutManager shortcutManager = new KeyboardShortcutManager();

    private TimelineControl timelineControl;
    private Map<TrimMethod, TrimStrategy> strategies;
    private TrimMethod currentMethod = TrimMethod.MANUAL;
    private boolean isRestoringMarkers = false;

    private PlaybackPreviewController previewController;
    private FileListCoordinator fileListCoordinator;
    private BatchExecutionCoordinator batchCoordinator;
    private RecipeDialogCoordinator recipeDialogCoordinator;

    @FXML
    public void initialize() {
        TrimFacade trimFacade = new TrimFacade();
        BatchProcessFacade batchFacade = new BatchProcessFacade(trimFacade, new TaskManager());

        strategies = Map.of(
                TrimMethod.MANUAL, new ManualTrimStrategy(trimFacade),
                TrimMethod.AUDIO_ANALYZER, new AudioAnalyzerStrategy(trimFacade, true)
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
                "0.6.0"
        ));
        batchCoordinator.setAutoSubmitPromptConsumer(this::promptAutoSubmitRecipe);

        setupTimelineCallbacks();
        fileListCoordinator.initialize();
        setupMethodSelector();
        refreshAccountMenuLabel();
        shortcutManager.attach(menuBar, new KeyboardShortcutManager.Actions(
                this::handlePlayPause,
                this::handleTrim,
                this::handleBatchTrim,
                this::handleSetStart,
                this::handleSetEnd,
                previewController::seekRelative,
                fileListCoordinator::removeSelectedFile
        ));
    }

    private void setupTimelineCallbacks() {
        timelineControl.setOnStartMarkerChanged(() -> {
            double time = timelineControl.getStartMarker();
            startTimeLabel.setText("START: " + PlaybackPreviewController.formatTime(time));
            if (!isRestoringMarkers) {
                fileListCoordinator.saveCurrentTrimToMemory();
                previewController.requestFramePreviewIfActive(time);
            }
        });

        timelineControl.setOnEndMarkerChanged(() -> {
            double time = timelineControl.getEndMarker();
            endTimeLabel.setText("END: " + PlaybackPreviewController.formatTime(time));
            if (!isRestoringMarkers) {
                fileListCoordinator.saveCurrentTrimToMemory();
                previewController.requestFramePreviewIfActive(time);
            }
        });

        timelineControl.setOnSeek(() -> previewController.seekFromTimeline(timelineControl.getCurrentTime()));
    }

    private void setupMethodSelector() {
        btnManual.setSelected(true);
        updateUIForMethod(TrimMethod.MANUAL);
    }

    private void updateUIForMethod(TrimMethod method) {
        boolean showImagePanels = (method == TrimMethod.MANUAL || method == TrimMethod.SCENE_DETECTOR);
        introImage.setVisible(showImagePanels);
        introImage.setManaged(showImagePanels);
        outroImage.setVisible(showImagePanels);
        outroImage.setManaged(showImagePanels);
    }

    @FXML
    private void handleMethodChange() {
        if (btnManual.isSelected()) {
            currentMethod = TrimMethod.MANUAL;
        } else if (btnAudio.isSelected()) {
            currentMethod = TrimMethod.AUDIO_ANALYZER;
            batchCoordinator.runAutoDetect(previewController::applyDetectionResult);
        } else if (btnScene.isSelected()) {
            currentMethod = TrimMethod.SCENE_DETECTOR;
            infoLabel.setText("Scene Detection is coming in v1.1 \u2014 use Manual or Audio mode for now");
        }
        updateUIForMethod(currentMethod);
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
            timelineControl.setStartMarker(time);
            startTimeLabel.setText("START: " + PlaybackPreviewController.formatTime(time));
            infoLabel.setText("Start: " + PlaybackPreviewController.formatTime(time));
        }
    }

    @FXML
    private void handleSetEnd() {
        double time = previewController.getCurrentPlaybackTime();
        if (time >= 0) {
            timelineControl.setEndMarker(time);
            endTimeLabel.setText("END: " + PlaybackPreviewController.formatTime(time));
            infoLabel.setText("End: " + PlaybackPreviewController.formatTime(time));
        }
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
