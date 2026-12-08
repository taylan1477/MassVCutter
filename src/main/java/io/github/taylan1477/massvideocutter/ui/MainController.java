package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.*;
import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import io.github.taylan1477.massvideocutter.core.ffmpeg.VideoPreviewHelper;
import io.github.taylan1477.massvideocutter.core.trimdb.EpisodeMatcher;
import io.github.taylan1477.massvideocutter.core.trimdb.RecipeManager;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.ProcessState;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import io.github.taylan1477.massvideocutter.model.VideoItem;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import io.github.taylan1477.massvideocutter.util.ProgressUpdater;
import io.github.taylan1477.massvideocutter.util.VideoFormats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class MainController {

    private static final Logger logger = LoggerFactory.getLogger(MainController.class);

    // UI Components
    @FXML private Label infoLabel;
    @FXML private ListView<VideoItem> fileListView;
    @FXML private ListView<String> inspector;
    @FXML private MenuBar menuBar;
    @FXML private ProgressBar progressBar;
    @FXML private MediaView mediaView;
    @FXML private ImageView framePreviewView;
    @FXML private ImageView introImage;
    @FXML private ImageView outroImage;

    // Timeline container (combined with waveform)
    @FXML private StackPane timelineContainer;

    // Time labels
    @FXML private Label startTimeLabel;
    @FXML private Label currentTimeLabel;
    @FXML private Label endTimeLabel;
    @FXML private Button btnPlayPause;

    // Method selector toggle buttons
    @FXML private ToggleButton btnManual;
    @FXML private ToggleButton btnAudio;
    @FXML private ToggleButton btnScene;
    @FXML private ToggleGroup methodGroup;

    // Core components
    private MediaPlayer mediaPlayer;
    private TrimFacade trimFacade = new TrimFacade();
    private BatchProcessFacade batchFacade;
    private Map<TrimMethod, TrimStrategy> strategies;

    // Son açılan klasör hafızası (Desktop varsayılan)
    private static File lastRecipeDirectory = new File(System.getProperty("user.home"), "Desktop");

    // Custom timeline control (with integrated waveform)
    private TimelineControl timelineControl;

    // State
    private TrimMethod currentMethod = TrimMethod.MANUAL;
    // Guard flag: marker'lar programatik set edilirken saveCurrentTrimToMemory()'nin tetiklenmemesi için
    private boolean isRestoringMarkers = false;

    // Hybrid preview state (non-H.264 / unplayable containers use FFmpeg frame preview)
    private volatile File framePreviewFile;
    private final java.util.concurrent.atomic.AtomicLong frameRequestSeq = new java.util.concurrent.atomic.AtomicLong(0);
    private final java.util.concurrent.ExecutorService frameExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "frame-preview-worker");
                t.setDaemon(true);
                return t;
            });

    @FXML
    public void initialize() {
        // Initialize core components
        TaskManager taskManager = new TaskManager();
        this.trimFacade = new TrimFacade();
        this.batchFacade = new BatchProcessFacade(trimFacade, taskManager);

        // Initialize strategies
        double silenceThreshold = -30.0;
        double minSilenceDuration = 5.0;
        FFmpegWrapper ffmpegWrapper = new FFmpegWrapper();

        strategies = Map.of(
                TrimMethod.MANUAL, new ManualTrimStrategy(trimFacade),
                TrimMethod.AUDIO_ANALYZER, new AudioAnalyzerStrategy(trimFacade, true) // Anime mode
        );

        // Setup components
        setupFileListView();
        setupInspector();
        setupDragAndDrop();
        setupMethodSelector();
        setupTimelineControl();
        setupKeyboardShortcuts();
    }

    private void setupFileListView() {
        fileListView.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        fileListView.setOnKeyPressed(event -> {
            if (event.getCode() == javafx.scene.input.KeyCode.DELETE || event.getCode() == javafx.scene.input.KeyCode.Q) {
                var selected = new ArrayList<>(fileListView.getSelectionModel().getSelectedItems());
                if (!selected.isEmpty()) {
                    selected.forEach(vi -> detectionResults.remove(vi.getFile()));
                    fileListView.getItems().removeAll(selected);
                    infoLabel.setText("Removed " + selected.size() + " files");
                }
                event.consume();
            }
        });

        fileListView.setCellFactory(param -> new ListCell<VideoItem>() {
            private final HBox root = new HBox(8);
            private final Label nameLabel = new Label();
            private final Label stateLabel = new Label();
            private final Region spacer = new Region();

            {
                root.setAlignment(Pos.CENTER_LEFT);
                root.getChildren().addAll(stateLabel, nameLabel);
                nameLabel.setMaxWidth(Double.MAX_VALUE);
                nameLabel.setTextOverrun(javafx.scene.control.OverrunStyle.CENTER_ELLIPSIS);
                nameLabel.getStyleClass().add("file-list-name");
                HBox.setHgrow(nameLabel, Priority.ALWAYS);
                stateLabel.setMinWidth(Region.USE_PREF_SIZE);
            }

            @Override
            protected void updateItem(VideoItem vi, boolean empty) {
                super.updateItem(vi, empty);
                if (empty || vi == null) {
                    setGraphic(null);
                    setText(null);
                    setContextMenu(null);
                    getStyleClass().removeAll("list-cell-checked", "list-cell-success", "list-cell-error", "list-cell-processing");
                    setTooltip(null);
                } else {
                    updateItemVisual(vi);
                    setGraphic(root);
                    setText(null);

                    // Context Menu
                    ContextMenu contextMenu = new ContextMenu();

                    MenuItem checkItem = new MenuItem(vi.isSelected() ? "\u2611 Uncheck Selected" : "\u2610 Check Selected");
                    checkItem.setOnAction(e -> {
                        boolean newState = !vi.isSelected();
                        var sel = new ArrayList<>(fileListView.getSelectionModel().getSelectedItems());
                        if (sel.isEmpty() || !sel.contains(vi)) {
                            sel.clear();
                            sel.add(vi);
                        }
                        sel.forEach(v -> v.setSelected(newState));
                        fileListView.refresh();
                    });

                    MenuItem checkAllItem = new MenuItem("\u2611 Check All");
                    checkAllItem.setOnAction(e -> {
                        fileListView.getItems().forEach(v -> v.setSelected(true));
                        fileListView.refresh();
                    });

                    MenuItem uncheckAllItem = new MenuItem("\u2610 Uncheck All");
                    uncheckAllItem.setOnAction(e -> {
                        fileListView.getItems().forEach(v -> v.setSelected(false));
                        fileListView.refresh();
                    });

                    MenuItem deleteItem = new MenuItem("Remove Selected (Q/Del)");
                    deleteItem.setOnAction(e -> {
                        var sel = new ArrayList<>(fileListView.getSelectionModel().getSelectedItems());
                        if (!sel.contains(vi)) {
                            sel.clear();
                            sel.add(vi);
                        }
                        sel.forEach(v -> detectionResults.remove(v.getFile()));
                        fileListView.getItems().removeAll(sel);
                        infoLabel.setText("Removed " + sel.size() + " files");
                    });

                    MenuItem openLocItem = new MenuItem("Open File Location");
                    openLocItem.setOnAction(e -> {
                        try {
                            java.awt.Desktop.getDesktop().open(vi.getFile().getParentFile());
                        } catch (Exception ex) {
                            logger.error("Failed to open file location", ex);
                        }
                    });

                    MenuItem applyToAllItem = new MenuItem("\uD83D\uDCCB Apply trim settings to all");
                    applyToAllItem.setOnAction(e -> applyCurrentTrimToAll());

                    MenuItem resetItem = new MenuItem("\u21BA Reset Markers (0 to Max)");
                    resetItem.setOnAction(e -> {
                        List<VideoItem> targetItems = fileListView.getItems().stream()
                                .filter(VideoItem::isSelected)
                                .collect(java.util.stream.Collectors.toList());
                                
                        if (targetItems.isEmpty() || !targetItems.contains(vi)) {
                            targetItems = java.util.Collections.singletonList(vi);
                        }
                        
                        for (VideoItem item : targetItems) {
                            detectionResults.remove(item.getFile());
                            item.setState(ProcessState.PENDING);
                        }
                        
                        VideoItem currentVi = fileListView.getSelectionModel().getSelectedItem();
                        double currentDuration = getCurrentVideoDuration();
                        if (targetItems.contains(currentVi) && currentDuration > 0) {
                            timelineControl.setStartMarker(0);
                            timelineControl.setEndMarker(currentDuration);
                            startTimeLabel.setText("START: 00:00");
                            endTimeLabel.setText("END: " + formatTime(currentDuration));
                        }
                        
                        fileListView.refresh();
                        
                        if (targetItems.size() == 1) {
                            infoLabel.setText("Markers reset for: " + targetItems.get(0).getName());
                        } else {
                            infoLabel.setText("Markers reset for " + targetItems.size() + " video(s)");
                        }
                    });

                    MenuItem copyPathItem = new MenuItem("\uD83D\uDCCB Copy File Path");
                    copyPathItem.setOnAction(e -> {
                        javafx.scene.input.ClipboardContent content = new javafx.scene.input.ClipboardContent();
                        content.putString(vi.getFile().getAbsolutePath());
                        javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
                        infoLabel.setText("Path copied to clipboard.");
                    });

                    MenuItem renameItem = new MenuItem("\u270F Rename Source File");
                    renameItem.setOnAction(e -> {
                        TextInputDialog dialog = new TextInputDialog(vi.getName());
                        dialog.setTitle("Rename File");
                        dialog.setHeaderText("Rename: " + vi.getName());
                        dialog.setContentText("New Name:");
                        dialog.getDialogPane().getStylesheets().add(getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css").toExternalForm());

                        dialog.showAndWait().ifPresent(newName -> {
                            if (newName.isEmpty() || newName.equals(vi.getName())) return;

                            File newFile = new File(vi.getFile().getParentFile(), newName);
                            if (newFile.exists()) {
                                infoLabel.setText("Error: A file with that name already exists.");
                                return;
                            }

                            boolean wasActive = vi.equals(fileListView.getSelectionModel().getSelectedItem());
                            if (wasActive && mediaPlayer != null) {
                                mediaPlayer.stop();
                                mediaPlayer.dispose();
                                mediaPlayer = null;
                            }

                            File oldFile = vi.getFile();
                            if (oldFile.renameTo(newFile)) {
                                var result = detectionResults.remove(oldFile);
                                vi.setFile(newFile);
                                if (result != null) {
                                    detectionResults.put(newFile, result);
                                }
                                updateItemVisual(vi);
                                if (wasActive) {
                                    playVideo(newFile);
                                }
                                infoLabel.setText("File renamed successfully.");
                            } else {
                                infoLabel.setText("Error: Rename failed. File might be in use.");
                            }
                        });
                    });

                    MenuItem exportSingleItem = new MenuItem("\uD83D\uDCE4 Export Only This Trim");
                    exportSingleItem.setOnAction(e -> {
                        File file = vi.getFile();
                        double duration = 0;
                        double start = 0;
                        double end = 0;

                        if (vi.equals(fileListView.getSelectionModel().getSelectedItem()) && getCurrentVideoDuration() > 0) {
                            duration = getCurrentVideoDuration();
                            start = timelineControl.getStartMarker();
                            end = timelineControl.getEndMarker();
                        } else {
                            var res = detectionResults.get(file);
                            if (res != null) {
                                duration = res.videoDuration;
                                start = res.recommendedTrimStart;
                                end = res.recommendedTrimEnd;
                            }
                        }

                        if (duration == 0) {
                            try {
                                duration = VolumeAnalyzer.getVideoDuration(file.getAbsolutePath());
                            } catch (Exception ex) {}
                        }

                        if (end == 0) end = duration;

                        TrimRecipe recipe = new TrimRecipe();
                        recipe.setSeries("Single Export");
                        recipe.setVersion(1);

                        EpisodeTrim ep = new EpisodeTrim();
                        ep.setEp(EpisodeMatcher.extractEpisodeNumber(file.getName(), null));
                        ep.setDuration(duration);
                        ep.setIntroEnd(start);
                        ep.setOutroStart(end);
                        ep.setOutroEnd(duration);

                        recipe.getEpisodes().add(ep);

                        FileChooser fileChooser = new FileChooser();
                        fileChooser.setTitle("Export Single Trim Recipe");
                        fileChooser.setInitialFileName(file.getName().replaceAll("\\.[^.]+$", "") + ".trimrecipe");
                        if (lastRecipeDirectory != null && lastRecipeDirectory.exists()) {
                            fileChooser.setInitialDirectory(lastRecipeDirectory);
                        }

                        File dest = fileChooser.showSaveDialog(fileListView.getScene().getWindow());
                        if (dest != null) {
                            lastRecipeDirectory = dest.getParentFile();
                            try {
                                new RecipeManager().exportRecipe(dest, recipe);
                                infoLabel.setText("Single recipe exported!");
                            } catch (Exception ex) {
                                logger.error("Failed single export", ex);
                            }
                        }
                    });

                    contextMenu.getItems().addAll(
                        checkItem,
                        checkAllItem,
                        uncheckAllItem,
                        new SeparatorMenuItem(),
                        deleteItem,
                        new SeparatorMenuItem(),
                        renameItem,
                        new SeparatorMenuItem(),
                        applyToAllItem,
                        resetItem,
                        exportSingleItem,
                        new SeparatorMenuItem(),
                        copyPathItem,
                        openLocItem
                    );
                    setContextMenu(contextMenu);
                }
            }

            private void updateItemVisual(VideoItem vi) {
                if (vi == null) return;
                nameLabel.setText(vi.getName());
                
                String tooltipText = vi.getName();

                // State indicator
                getStyleClass().removeAll("list-cell-checked", "list-cell-success", "list-cell-error", "list-cell-processing");
                stateLabel.setText(""); // Remove emojis

                switch (vi.getState()) {
                    case PROCESSING -> {
                        getStyleClass().add("list-cell-processing");
                    }
                    case SUCCESS -> {
                        getStyleClass().add("list-cell-success");
                    }
                    case ERROR -> {
                        getStyleClass().add("list-cell-error");
                        if (vi.getErrorMessage() != null) {
                            tooltipText += "\nError: " + vi.getErrorMessage();
                        }
                    }
                }
                
                setTooltip(new Tooltip(tooltipText));

                // Checked indicator (checkbox-like)
                if (vi.isSelected()) {
                    if (!getStyleClass().contains("list-cell-checked")) {
                        getStyleClass().add("list-cell-checked");
                    }
                } else {
                    getStyleClass().remove("list-cell-checked");
                }
            }
        });

        // Video seçimi: tıklanan videoyu oynat
        fileListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVi, newVi) -> {
            // 1. Ayrılmadan önce eski videonun trim ayarlarını kaydet
            if (oldVi != null) {
                saveCurrentTrimForFile(oldVi.getFile());
            }

            // 2. Yeni videoya geç (restoration setOnReady içinde gerçekleşecek)
            if (newVi != null) {
                playVideo(newVi.getFile());
            }
        });
    }


    private void setupInspector() {
        inspector.setCellFactory(param -> new ListCell<String>() {
            private final javafx.scene.control.Label label = new javafx.scene.control.Label();
            {
                label.setWrapText(true);
                // Keep style consistent with the theme, use padding to adjust height and alignment
                label.getStyleClass().add("inspector-label");
                // Bind width to ListView width so the text knows when to wrap
                label.prefWidthProperty().bind(inspector.widthProperty().subtract(24));
            }
            
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    label.setText(item);
                    setGraphic(label);
                    setText(null);
                    // Force minimum height to ensure it fits ~2 lines
                    setMinHeight(50.0);
                }
            }
        });
    }

    private void setupDragAndDrop() {
        fileListView.setOnDragOver(event -> {
            if (event.getGestureSource() != fileListView && event.getDragboard().hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY);
            }
            event.consume();
        });

        fileListView.setOnDragEntered(event -> {
            if (event.getDragboard().hasFiles()) {
                fileListView.setStyle("-fx-border-color: #FFA500; -fx-border-width: 2px; -fx-border-style: dashed;");
            }
        });

        fileListView.setOnDragExited(event -> fileListView.setStyle(""));

        fileListView.setOnDragDropped(event -> {
            var db = event.getDragboard();
            boolean success = false;

            if (db.hasFiles()) {
                for (File file : db.getFiles()) {
                    if (isVideoFile(file) && findVideoItem(file) == null) {
                        fileListView.getItems().add(new VideoItem(file));
                        success = true;
                    }
                }

                if (!fileListView.getItems().isEmpty() && fileListView.getSelectionModel().isEmpty()) {
                    fileListView.getSelectionModel().select(0);
                }

                if (success) {
                    infoLabel.setText(db.getFiles().size() + " file(s) added");
                }
            }

            event.setDropCompleted(success);
            event.consume();
        });
    }

    private boolean isVideoFile(File file) {
        return VideoFormats.isVideoFile(file);
    }

    private void setupMethodSelector() {
        btnManual.setSelected(true);
        updateUIForMethod(TrimMethod.MANUAL);
    }

    @FXML
    private void handleMethodChange() {
        if (btnManual.isSelected()) {
            currentMethod = TrimMethod.MANUAL;
        } else if (btnAudio.isSelected()) {
            currentMethod = TrimMethod.AUDIO_ANALYZER;
            // Auto-detect intro/outro when Audio mode is selected
            runAutoDetect();
        } else if (btnScene.isSelected()) {
            currentMethod = TrimMethod.SCENE_DETECTOR;
            infoLabel.setText("Scene Detection is coming in v1.1 \u2014 use Manual or Audio mode for now");
        }

        updateUIForMethod(currentMethod);
    }

    /**
     * Automatically detect intro/outro for ALL videos in the list
     */
    private void runAutoDetect() {
        List<File> files = fileListView.getItems().stream().map(VideoItem::getFile).collect(java.util.stream.Collectors.toList());
        if (files.isEmpty()) {
            infoLabel.setText("Add videos first!");
            return;
        }

        infoLabel.setText("Analyzing " + files.size() + " video(s)...");
        progressBar.setProgress(0);

        // Store detection results for each file
        java.util.Map<File, VolumeAnalyzer.IntroOutroResult> results = new java.util.concurrent.ConcurrentHashMap<>();

        Task<Void> batchTask = new Task<>() {
            @Override
            protected Void call() throws Exception {
                VolumeAnalyzer analyzer = new VolumeAnalyzer();
                
                for (int i = 0; i < files.size(); i++) {
                    File file = files.get(i);
                    final int index = i;
                    
                    Platform.runLater(() -> {
                        infoLabel.setText("Analyzing " + (index + 1) + "/" + files.size() + ": " + file.getName());
                    });

                    try {
                        VolumeAnalyzer.IntroOutroResult result = analyzer.detectIntroOutro(file.getAbsolutePath());
                        if (result != null) {
                            results.put(file, result);
                            
                            // Log to inspector
                            final String logEntry = String.format("✓ %s | Intro: 0-%ss | Outro: %s",
                                    file.getName().substring(0, Math.min(20, file.getName().length())),
                                    formatTime(result.introEnd),
                                    result.outroStart > 0 ? formatTime(result.outroStart) + "s" : "N/A");
                            Platform.runLater(() -> inspector.getItems().add(logEntry));
                        } else {
                            Platform.runLater(() -> inspector.getItems().add("✗ " + file.getName() + " - No detection"));
                        }
                    } catch (Exception e) {
                        logger.error("Failed to analyze: {} - {}", file.getName(), e.getMessage());
                        Platform.runLater(() -> inspector.getItems().add("✗ " + file.getName() + " - Error"));
                    }

                    // Update progress
                    final double progress = (double) (i + 1) / files.size();
                    Platform.runLater(() -> progressBar.setProgress(progress));
                }
                return null;
            }
        };

        batchTask.setOnSucceeded(e -> {
            progressBar.setProgress(1.0);
            
            int detected = results.size();
            infoLabel.setText("Analysis complete: " + detected + "/" + files.size() + " videos detected");

            // Apply result to currently selected video
            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            if (selectedVi != null && results.containsKey(selectedVi.getFile())) {
                applyDetectionResult(results.get(selectedVi.getFile()));
            }

            // Store results for later use
            detectionResults = results;
        });

        batchTask.setOnFailed(e -> {
            progressBar.setProgress(0);
            infoLabel.setText("Analysis failed: " + batchTask.getException().getMessage());
        });

        new Thread(batchTask).start();
    }

    // Store detection results for all videos
    private java.util.Map<File, VolumeAnalyzer.IntroOutroResult> detectionResults = new java.util.HashMap<>();

    /**
     * Helper: find the VideoItem in the list for a given File.
     */
    private VideoItem findVideoItem(File file) {
        if (file == null) return null;
        for (VideoItem item : fileListView.getItems()) {
            if (item.getFile().equals(file)) return item;
        }
        return null;
    }

    /**
     * Apply detection result to timeline
     */
    private void applyDetectionResult(VolumeAnalyzer.IntroOutroResult result) {
        isRestoringMarkers = true;
        try {
            timelineControl.setStartMarker(result.recommendedTrimStart);
            timelineControl.setEndMarker(result.recommendedTrimEnd);
            startTimeLabel.setText("START: " + formatTime(result.recommendedTrimStart));
            endTimeLabel.setText("END: " + formatTime(result.recommendedTrimEnd));

            String info = String.format("Intro: 0-%ss | Outro: %s | Trim: %s-%s",
                    formatTime(result.introEnd),
                    result.outroStart > 0 ? formatTime(result.outroStart) + "s" : "N/A",
                    formatTime(result.recommendedTrimStart),
                    formatTime(result.recommendedTrimEnd));
            infoLabel.setText(info);
        } finally {
            isRestoringMarkers = false;
        }
    }

    private void updateUIForMethod(TrimMethod method) {
        boolean showImagePanels = (method == TrimMethod.MANUAL || method == TrimMethod.SCENE_DETECTOR);

        introImage.setVisible(showImagePanels);
        introImage.setManaged(showImagePanels);
        outroImage.setVisible(showImagePanels);
        outroImage.setManaged(showImagePanels);
    }

    private void setupTimelineControl() {
        timelineControl = new TimelineControl();
        timelineContainer.getChildren().clear();
        timelineContainer.getChildren().add(timelineControl);

        timelineControl.setOnStartMarkerChanged(() -> {
            double time = timelineControl.getStartMarker();
            startTimeLabel.setText("START: " + formatTime(time));
            // Sadece kullanıcı manuel hareket ettirdiğinde kaydet, programatik restore sırasında değil
            if (!isRestoringMarkers) {
                saveCurrentTrimToMemory();
                if (framePreviewFile != null) {
                    requestFramePreview(framePreviewFile, time);
                }
            }
        });

        timelineControl.setOnEndMarkerChanged(() -> {
            double time = timelineControl.getEndMarker();
            endTimeLabel.setText("END: " + formatTime(time));
            // Sadece kullanıcı manuel hareket ettirdiğinde kaydet, programatik restore sırasında değil
            if (!isRestoringMarkers) {
                saveCurrentTrimToMemory();
                if (framePreviewFile != null) {
                    requestFramePreview(framePreviewFile, time);
                }
            }
        });

        timelineControl.setOnSeek(() -> {
            double time = timelineControl.getCurrentTime();
            if (mediaPlayer != null) {
                mediaPlayer.seek(javafx.util.Duration.seconds(time));
                currentTimeLabel.setText(formatTime(time) + " / " + formatTime(timelineControl.getDuration()));
            } else if (framePreviewFile != null) {
                currentTimeLabel.setText(formatTime(time) + " / " + formatTime(timelineControl.getDuration()));
                requestFramePreview(framePreviewFile, time);
            }
        });
    }

    /**
     * O an seçili videonun güncel marker ayarlarını detectionResults hafızasına kaydeder.
     * Hem manual ince ayar hem de Audio Analyzer ile çalışır.
     */
    private void saveCurrentTrimToMemory() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi == null) return;
        saveCurrentTrimForFile(selectedVi.getFile());
    }

    /**
     * Belirtilen dosya için o anki marker değerlerini hafızaya kaydeder.
     * Video switch sırasında oldFile için çağrılır.
     */
    private void saveCurrentTrimForFile(File file) {
        if (file == null) return;

        double start = timelineControl.getStartMarker();
        double end = timelineControl.getEndMarker();

        // Süreyi güvenli oku: mediaPlayer hazır değilse timeline fallback
        double duration = getCurrentVideoDuration();

        // end marker 0 ise ve geçerli bir süre varsa max'a eşitle
        if (end <= 0 && duration > 0) end = duration;

        VolumeAnalyzer.IntroOutroResult mockResult = new VolumeAnalyzer.IntroOutroResult(
                0, start, end, duration, start, end, duration
        );
        detectionResults.put(file, mockResult);
    }

    /**
     * O anki aktif videonun trim ayarlarını listedeki TÜM videolara uygular.
     * Context Menu'deki "Apply trim settings to all" seçeneği bunu çağırır.
     */
    private void applyCurrentTrimToAll() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        double selectedDuration = getCurrentVideoDuration();
        if (selectedVi == null || selectedDuration <= 0) {
            infoLabel.setText("Please select a video first.");
            return;
        }

        double start = timelineControl.getStartMarker();
        double end = timelineControl.getEndMarker();

        for (VideoItem vi : fileListView.getItems()) {
            File file = vi.getFile();
            double duration = file.equals(selectedVi.getFile())
                    ? selectedDuration
                    : 0;

            VolumeAnalyzer.IntroOutroResult result = new VolumeAnalyzer.IntroOutroResult(
                    0, start, end, duration, start, end, duration
            );
            detectionResults.put(file, result);
        }

        int count = fileListView.getItems().size();
        String msg = String.format("\uD83D\uDCCB Applied [%s \u2013 %s] to %d file(s)",
                formatTime(start), formatTime(end), count);
        inspector.getItems().add(msg);
        infoLabel.setText("Settings applied to " + count + " file(s)");
    }

    @FXML
    private void handleImportButtonAction() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Videos");
        fileChooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Video Files", VideoFormats.getFileChooserPatterns()),
                new FileChooser.ExtensionFilter("All Files", "*.*")
        );
        
        String lastDirStr = AppSettings.getInstance().getLastOpenedDirectory();
        if (lastDirStr != null && !lastDirStr.isEmpty()) {
            File lastDir = new File(lastDirStr);
            if (lastDir.exists() && lastDir.isDirectory()) {
                fileChooser.setInitialDirectory(lastDir);
            }
        }
        
        List<File> selectedFiles = fileChooser.showOpenMultipleDialog(new Stage());

        if (selectedFiles != null && !selectedFiles.isEmpty()) {
            AppSettings.getInstance().setLastOpenedDirectory(selectedFiles.get(0).getParentFile().getAbsolutePath());
            AppSettings.getInstance().save();
            
            for (File file : selectedFiles) {
                if (findVideoItem(file) == null) {
                    fileListView.getItems().add(new VideoItem(file));
                }
            }

            if (!fileListView.getItems().isEmpty()) {
                fileListView.getSelectionModel().select(0);
            }

            infoLabel.setText(selectedFiles.size() + " file(s) added");
        }
    }

    // Waveform cache to avoid reloading
    private java.util.Map<String, double[]> waveformCache = new java.util.HashMap<>();

    private double getCurrentVideoDuration() {
        if (mediaPlayer != null) {
            Duration d = mediaPlayer.getTotalDuration();
            if (d != null && !d.isUnknown() && !d.isIndefinite()) {
                return d.toSeconds();
            }
        }
        return timelineControl != null ? timelineControl.getDuration() : 0;
    }

    private void showLivePlayerMode() {
        framePreviewFile = null;
        if (framePreviewView != null) {
            framePreviewView.setImage(null);
            framePreviewView.setVisible(false);
            framePreviewView.setManaged(false);
        }
        if (mediaView != null) {
            mediaView.setVisible(true);
            mediaView.setManaged(true);
        }
    }

    private void showFramePreviewMode(File file) {
        framePreviewFile = file;
        if (mediaView != null) {
            mediaView.setMediaPlayer(null);
            mediaView.setVisible(false);
            mediaView.setManaged(false);
        }
        if (framePreviewView != null) {
            framePreviewView.setVisible(true);
            framePreviewView.setManaged(true);
        }
    }

    private void playVideo(File file) {
        if (mediaPlayer != null) {
            mediaPlayer.stop();
            mediaPlayer.dispose();
            mediaPlayer = null;
        }
        if (mediaView != null) {
            mediaView.setMediaPlayer(null);
        }
        showLivePlayerMode();

        playWithMediaPlayer(file, file, false);
    }

    private void playWithMediaPlayer(File originalFile, File mediaFile, boolean isRemuxedPreview) {
        try {
            Media media = new Media(mediaFile.toURI().toString());
            mediaPlayer = new MediaPlayer(media);
            showLivePlayerMode();
            mediaView.setMediaPlayer(mediaPlayer);
        } catch (Exception e) {
            if (!isRemuxedPreview) {
                logger.info("JavaFX preview not supported for {}, starting hybrid preview: {}", originalFile.getName(), e.getMessage());
                loadHybridPreview(originalFile);
            } else {
                logger.warn("Remuxed preview failed to load for {}, falling back to frame preview", originalFile.getName(), e);
                activateFramePreview(originalFile, getCurrentVideoDuration(), "remux-fallback");
            }
            return;
        }

        // SET VOLUME TO MAXIMUM
        mediaPlayer.setVolume(1.0);

        mediaPlayer.setOnError(() -> {
            logger.info("JavaFX MediaPlayer error for {} (remuxed={})", originalFile.getName(), isRemuxedPreview);
            if (mediaPlayer != null) {
                mediaPlayer.dispose();
                mediaPlayer = null;
            }
            if (mediaView != null) {
                mediaView.setMediaPlayer(null);
            }
            if (!isRemuxedPreview) {
                loadHybridPreview(originalFile);
            } else {
                activateFramePreview(originalFile, getCurrentVideoDuration(), "remux-fallback");
            }
        });

        String readyMsg = isRemuxedPreview
                ? "Ready (Live Preview via fast remux — ." + VideoFormats.getExtension(originalFile.getName()) + ")"
                : "Ready";

        mediaPlayer.setOnReady(() -> {
            double duration = mediaPlayer.getMedia().getDuration().toSeconds();
            initializeTimelineAndWaveform(originalFile, duration, readyMsg);

            // Sync playback position
            mediaPlayer.currentTimeProperty().addListener((obs, oldTime, newTime) -> {
                double current = newTime.toSeconds();
                timelineControl.setCurrentTime(current);
                currentTimeLabel.setText(formatTime(current) + " / " + formatTime(duration));
            });

            // Update Play/Pause button UI when state changes
            mediaPlayer.statusProperty().addListener((obs, oldStatus, newStatus) -> {
                if (btnPlayPause != null) {
                    if (newStatus == MediaPlayer.Status.PLAYING) {
                        btnPlayPause.setText("⏸"); // Pause symbol
                    } else {
                        btnPlayPause.setText("▶"); // Play symbol
                    }
                }
            });
        });

        // Don't auto-play - let user click play button
        mediaPlayer.pause();
    }

    /**
     * Hybrid preview for formats JavaFX MediaPlayer cannot open natively (MKV, AVI, WEBM, TS, WMV, etc.):
     * - H.264 stream: fast-remuxes to cached temp MP4 for full live playback.
     * - Other codecs (HEVC, VP9, AV1, etc.): instant in-memory FFmpeg frame preview on seek/marker drag.
     */
    private void loadHybridPreview(File file) {
        infoLabel.setText("Probing video format...");
        Task<VideoPreviewHelper.ProbeInfo> probeTask = new Task<>() {
            @Override
            protected VideoPreviewHelper.ProbeInfo call() {
                return VideoPreviewHelper.probe(file);
            }
        };

        probeTask.setOnSucceeded(e -> {
            if (!isStillSelected(file)) return;

            VideoPreviewHelper.ProbeInfo probe = probeTask.getValue();
            if (probe == null || probe.durationSeconds() <= 0) {
                infoLabel.setText("Error: Could not read video metadata for " + file.getName());
                return;
            }

            if (probe.isH264()) {
                // Path 1: Fast remux H.264 -> cached temp MP4 for full live playback
                infoLabel.setText("Preparing live preview (fast remux)...");
                Task<File> remuxTask = new Task<>() {
                    @Override
                    protected File call() {
                        return VideoPreviewHelper.remuxToPreviewMp4(file);
                    }
                };
                remuxTask.setOnSucceeded(ev -> {
                    if (!isStillSelected(file)) return;
                    File previewMp4 = remuxTask.getValue();
                    if (previewMp4 != null && previewMp4.exists()) {
                        playWithMediaPlayer(file, previewMp4, true);
                    } else {
                        activateFramePreview(file, probe.durationSeconds(), probe.videoCodec());
                    }
                });
                remuxTask.setOnFailed(ev -> {
                    if (!isStillSelected(file)) return;
                    activateFramePreview(file, probe.durationSeconds(), probe.videoCodec());
                });
                Thread t = new Thread(remuxTask, "preview-remux-worker");
                t.setDaemon(true);
                t.start();
            } else {
                // Path 3: Non-H.264 (HEVC, VP9, AV1, etc.) -> instant FFmpeg frame preview
                activateFramePreview(file, probe.durationSeconds(), probe.videoCodec());
            }
        });

        probeTask.setOnFailed(e -> {
            logger.error("Failed to probe video: {}", file.getName(), probeTask.getException());
            infoLabel.setText("Error: Could not load " + file.getName());
        });

        Thread t = new Thread(probeTask, "ffprobe-hybrid-loader");
        t.setDaemon(true);
        t.start();
    }

    private void activateFramePreview(File file, double duration, String codec) {
        showFramePreviewMode(file);
        String codecLabel = (codec != null && !codec.isBlank()) ? codec.toUpperCase() : VideoFormats.getExtension(file.getName()).toUpperCase();
        String msg = "Ready (Frame Preview: " + codecLabel + " — drag timeline/markers to inspect)";
        initializeTimelineAndWaveform(file, duration, msg);
        requestFramePreview(file, timelineControl.getStartMarker());
    }

    private void requestFramePreview(File file, double timeSeconds) {
        if (file == null || framePreviewView == null) return;
        long seq = frameRequestSeq.incrementAndGet();
        frameExecutor.submit(() -> {
            // Skip stale queued requests while user is dragging rapidly
            if (seq != frameRequestSeq.get() || !file.equals(framePreviewFile)) {
                return;
            }
            byte[] jpeg = VideoPreviewHelper.extractFrameJpeg(file, timeSeconds);
            if (jpeg == null || seq != frameRequestSeq.get() || !file.equals(framePreviewFile)) {
                return;
            }
            Image img = new Image(new java.io.ByteArrayInputStream(jpeg));
            Platform.runLater(() -> {
                if (file.equals(framePreviewFile) && framePreviewView != null) {
                    framePreviewView.setImage(img);
                }
            });
        });
    }

    private boolean isStillSelected(File file) {
        VideoItem current = fileListView.getSelectionModel().getSelectedItem();
        return current != null && file.equals(current.getFile());
    }

    private void initializeTimelineAndWaveform(File file, double duration, String readyMessage) {
        String filePath = file.getAbsolutePath();

        // setDuration()'yi da flag kapsamına al:
        // setDuration() içeride setEndMarker(duration) çağırabilir,
        // bu da saveCurrentTrimToMemory()'yi tetikler ve hafizayi bozar.
        isRestoringMarkers = true;
        try {
            timelineControl.setDuration(duration);

            if (detectionResults.containsKey(file)) {
                VolumeAnalyzer.IntroOutroResult result = detectionResults.get(file);
                timelineControl.setStartMarker(result.recommendedTrimStart);
                timelineControl.setEndMarker(result.recommendedTrimEnd);
                startTimeLabel.setText("START: " + formatTime(result.recommendedTrimStart));
                endTimeLabel.setText("END: " + formatTime(result.recommendedTrimEnd));
            } else {
                timelineControl.setStartMarker(0);
                timelineControl.setEndMarker(duration);
                startTimeLabel.setText("START: 00:00");
                endTimeLabel.setText("END: " + formatTime(duration));
            }
        } finally {
            isRestoringMarkers = false;
        }

        currentTimeLabel.setText("00:00 / " + formatTime(duration));

        // Load waveform - use cache if available
        if (waveformCache.containsKey(filePath)) {
            timelineControl.setWaveformData(waveformCache.get(filePath));
            infoLabel.setText(readyMessage);
        } else {
            infoLabel.setText("Loading waveform...");
            timelineControl.loadWaveform(filePath)
                    .thenAccept(waveformData -> Platform.runLater(() -> {
                        if (waveformData != null) {
                            waveformCache.put(filePath, waveformData);
                        }
                        infoLabel.setText(readyMessage);
                    }));
        }
    }

    private String formatTime(double seconds) {
        int total = (int) seconds;
        int h = total / 3600;
        int m = (total % 3600) / 60;
        int s = total % 60;
        if (h > 0) {
            return String.format("%d:%02d:%02d", h, m, s);
        }
        return String.format("%02d:%02d", m, s);
    }

    @FXML
    private void handlePlayPause() {
        if (mediaPlayer != null) {
            if (mediaPlayer.getStatus() == MediaPlayer.Status.PLAYING) {
                mediaPlayer.pause();
            } else {
                mediaPlayer.play();
            }
        }
    }

    @FXML
    private void handleForward() {
        seekRelative(10);
    }

    @FXML
    private void handleRewind() {
        seekRelative(-10);
    }

    @FXML
    private void handleSetStart() {
        double time = (mediaPlayer != null)
                ? mediaPlayer.getCurrentTime().toSeconds()
                : (framePreviewFile != null ? timelineControl.getCurrentTime() : -1);
        if (time >= 0) {
            timelineControl.setStartMarker(time);
            startTimeLabel.setText("START: " + formatTime(time));
            infoLabel.setText("Start: " + formatTime(time));
        }
    }

    @FXML
    private void handleSetEnd() {
        double time = (mediaPlayer != null)
                ? mediaPlayer.getCurrentTime().toSeconds()
                : (framePreviewFile != null ? timelineControl.getCurrentTime() : -1);
        if (time >= 0) {
            timelineControl.setEndMarker(time);
            endTimeLabel.setText("END: " + formatTime(time));
            infoLabel.setText("End: " + formatTime(time));
        }
    }

    @FXML
    private void handleTrim() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi == null) {
            infoLabel.setText("Select a video first!");
            return;
        }

        File file = selectedVi.getFile();
        String input = file.getAbsolutePath();
        String output = AppSettings.getInstance().getOutputPath(input);
        TrimStrategy strategy = strategies.get(currentMethod);

        if (strategy == null) {
            infoLabel.setText("Method not implemented yet");
            return;
        }

        double start = timelineControl.getStartMarker();
        double end = timelineControl.getEndMarker();

        progressBar.setProgress(-1);
        infoLabel.setText("Processing...");
        selectedVi.setState(ProcessState.PROCESSING);
        fileListView.refresh();

        Task<Boolean> task = new Task<>() {
            @Override
            protected Boolean call() throws Exception {
                return strategy.trim(input, output, start, end);
            }
        };

        progressBar.progressProperty().bind(task.progressProperty());

        task.setOnSucceeded(e -> {
            progressBar.progressProperty().unbind();
            progressBar.setProgress(1);
            if (task.getValue()) {
                selectedVi.setState(ProcessState.SUCCESS);
                selectedVi.setSelected(false); // Otomatik temizlik
                infoLabel.setText("Trim successful!");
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

        new Thread(task).start();
    }

    @FXML
    private void handleBatchTrim() {
        // Sadece checked olan videoları işle, hiç checked yoksa tümünü işle
        List<VideoItem> targetItems = fileListView.getItems().stream()
                .filter(VideoItem::isSelected)
                .collect(java.util.stream.Collectors.toList());

        if (targetItems.isEmpty()) {
            targetItems = new ArrayList<>(fileListView.getItems());
        }

        List<File> files = targetItems.stream().map(VideoItem::getFile).collect(java.util.stream.Collectors.toList());
        TrimStrategy strategy = strategies.get(currentMethod);

        if (files.isEmpty()) {
            infoLabel.setText("Add files first!");
            return;
        }

        if (strategy == null) {
            infoLabel.setText("Method not implemented yet");
            return;
        }

        double start = timelineControl.getStartMarker();
        double end = timelineControl.getEndMarker();

        // Tüm hedefleri PROCESSING yap
        List<VideoItem> finalTargetItems = targetItems;
        finalTargetItems.forEach(vi -> vi.setState(ProcessState.PROCESSING));
        fileListView.refresh();

        progressBar.setProgress(0);
        inspector.getItems().clear();

        ProgressUpdater updater = new ProgressUpdater(files.size(), (progress, file) -> {
            Platform.runLater(() -> {
                progressBar.setProgress(progress);
                VideoItem vi = findVideoItem(file);
                if (vi != null) {
                    vi.setState(ProcessState.SUCCESS);
                    vi.setSelected(false); // Otomatik temizlik
                }
                inspector.getItems().add(file.getName() + " → done ✓");
                if (progress >= 1.0) {
                    infoLabel.setText("Batch trim complete!");
                }
                fileListView.refresh();
            });
        });

        batchFacade.processAll(files, start, end, updater);
    }

    @FXML
    private void handleIntroClick() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Intro Reference Image");
        fileChooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Image Files", "*.png", "*.jpg", "*.jpeg")
        );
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
                new FileChooser.ExtensionFilter("Image Files", "*.png", "*.jpg", "*.jpeg")
        );
        File selectedFile = fileChooser.showOpenDialog(outroImage.getScene().getWindow());

        if (selectedFile != null) {
            outroImage.setImage(new Image(selectedFile.toURI().toString()));
        }
    }

    @FXML
    private void handleAbout() {
        Alert about = new Alert(Alert.AlertType.NONE);
        about.setTitle("About MassVCutter");
        about.setHeaderText("MassVCutter v0.6.0");

        // Custom content with clickable GitHub link
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8);
        content.setPadding(new javafx.geometry.Insets(10));

        Label titleLabel = new Label("MassVCutter");
        titleLabel.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #FFA500;");

        Label versionLabel = new Label("Version 0.6.0");
        versionLabel.setStyle("-fx-font-size: 13px; -fx-text-fill: #cccccc;");

        Label descLabel = new Label("Mass Video Cutter — Batch trim tool with\naudio-based intro/outro detection for anime.");
        descLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: #aaaaaa;");
        descLabel.setWrapText(true);

        Label devLabel = new Label("Developer: Taylan Özgür Özdemir");
        devLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: #cccccc;");

        javafx.scene.control.Hyperlink githubLink = new javafx.scene.control.Hyperlink("github.com/taylan1477/MassVCutter");
        githubLink.setStyle("-fx-font-size: 12px; -fx-text-fill: #00BFFF;");
        githubLink.setOnAction(e -> {
            try {
                java.awt.Desktop.getDesktop().browse(new java.net.URI("https://github.com/taylan1477/MassVCutter"));
            } catch (Exception ex) {
                logger.error("Failed to open GitHub link", ex);
            }
        });

        Label licenseLabel = new Label("License: MIT");
        licenseLabel.setStyle("-fx-font-size: 11px; -fx-text-fill: #888888;");

        Label techLabel = new Label("Built with Java 23 • JavaFX 23 • FFmpeg");
        techLabel.setStyle("-fx-font-size: 11px; -fx-text-fill: #888888;");

        content.getChildren().addAll(titleLabel, versionLabel, descLabel, 
                new javafx.scene.control.Separator(),
                devLabel, githubLink,
                new javafx.scene.control.Separator(),
                licenseLabel, techLabel);

        about.getDialogPane().setContent(content);
        about.getDialogPane().setPrefWidth(360);
        about.getButtonTypes().add(ButtonType.CLOSE);

        // Apply dark styling to match the app
        about.getDialogPane().setStyle(
                "-fx-background-color: #2b2b2b;" +
                "-fx-border-color: #FFA500; -fx-border-width: 1px;"
        );
        about.getDialogPane().lookup(".header-panel").setStyle(
                "-fx-background-color: #1a1a1a;"
        );

        about.showAndWait();
    }

    // ============================
    // Keyboard Shortcuts
    // ============================

    private void setupKeyboardShortcuts() {
        // Attach after scene is available
        Platform.runLater(() -> {
            Scene scene = menuBar.getScene();
            if (scene == null) return;

            scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                // Don't intercept if a text field is focused
                if (scene.getFocusOwner() instanceof TextField) return;

                boolean shift = event.isShiftDown();

                switch (event.getCode()) {
                    case SPACE -> {
                        handlePlayPause();
                        event.consume();
                    }
                    case ENTER -> {
                        if (shift) {
                            handleTrim();
                        } else {
                            handleBatchTrim();
                        }
                        event.consume();
                    }
                    case W -> {
                        handleSetStart();
                        event.consume();
                    }
                    case S -> {
                        if (!event.isControlDown()) { // Don't capture Ctrl+S
                            handleSetEnd();
                            event.consume();
                        }
                    }
                    case A -> {
                        if (!event.isControlDown()) {
                            seekRelative(shift ? -30 : -5);
                            event.consume();
                        }
                    }
                    case D -> {
                        seekRelative(shift ? 30 : 5);
                        event.consume();
                    }
                    case LEFT -> {
                        seekRelative(shift ? -30 : -5);
                        event.consume();
                    }
                    case RIGHT -> {
                        seekRelative(shift ? 30 : 5);
                        event.consume();
                    }
                    case Q, DELETE -> {
                        removeSelectedFile();
                        event.consume();
                    }
                    default -> {}
                }
            });

            logger.info("Keyboard shortcuts registered");
        });
    }

    private void seekRelative(double seconds) {
        if (mediaPlayer != null) {
            double currentSec = mediaPlayer.getCurrentTime().toSeconds();
            double targetSec = Math.max(0, Math.min(currentSec + seconds, mediaPlayer.getTotalDuration().toSeconds()));

            mediaPlayer.seek(Duration.seconds(targetSec));
            timelineControl.setCurrentTime(targetSec);

            logger.debug("Seek: {}s → {}s", String.format("%.1f", currentSec), String.format("%.1f", targetSec));
        } else if (framePreviewFile != null) {
            double duration = timelineControl.getDuration();
            if (duration <= 0) return;
            double currentSec = timelineControl.getCurrentTime();
            double targetSec = Math.max(0, Math.min(currentSec + seconds, duration));

            timelineControl.setCurrentTime(targetSec);
            currentTimeLabel.setText(formatTime(targetSec) + " / " + formatTime(duration));
            requestFramePreview(framePreviewFile, targetSec);
        }
    }

    private void removeSelectedFile() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi != null) {
            detectionResults.remove(selectedVi.getFile());
            fileListView.getItems().remove(selectedVi);
            infoLabel.setText("Removed: " + selectedVi.getName());
            logger.debug("Removed file: {}", selectedVi.getName());

            // If no files left, clear player
            if (fileListView.getItems().isEmpty() && mediaPlayer != null) {
                mediaPlayer.stop();
                mediaPlayer.dispose();
                mediaPlayer = null;
            }
        }
    }

    // ============================
    // Settings Dialog
    // ============================

    @FXML
    private void handleSettings() {
        try {
            FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(
                    getClass().getResource("/io/github/taylan1477/massvideocutter/settings.fxml")));
            Parent root = loader.load();

            Stage settingsStage = new Stage();
            settingsStage.setTitle("Settings — MassVCutter");
            settingsStage.initModality(Modality.APPLICATION_MODAL);
            settingsStage.initOwner(menuBar.getScene().getWindow());

            Scene scene = new Scene(root);
            // Apply same stylesheet
            scene.getStylesheets().add(Objects.requireNonNull(
                    getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css")).toExternalForm());

            settingsStage.setScene(scene);
            settingsStage.setResizable(false);
            settingsStage.showAndWait();
        } catch (Exception e) {
            logger.error("Failed to open Settings dialog", e);
        }
    }

    @FXML
    private void handleBrowseTrimDb() {
        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource("/io/github/taylan1477/massvideocutter/trimdb_browser.fxml"));
            Parent root = loader.load();

            TrimDbBrowserController controller = loader.getController();

            Stage stage = new Stage();
            stage.setTitle("TrimDB Browser");
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.initOwner(menuBar.getScene().getWindow());
            stage.setScene(new Scene(root));
            stage.setResizable(true);

            // Apply dark theme
            stage.getScene().getStylesheets().add(Objects.requireNonNull(
                    getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css")).toExternalForm());

            stage.showAndWait();

            // If user selected and applied a recipe, apply it to loaded videos
            if (controller.isApplied() && controller.getSelectedRecipe() != null) {
                TrimRecipe recipe = controller.getSelectedRecipe();
                applyRecipeToLoadedVideos(recipe);
            }
        } catch (Exception e) {
            logger.error("Failed to open TrimDB Browser", e);
            infoLabel.setText("Error opening TrimDB Browser.");
        }
    }

    /**
     * Applies a TrimRecipe's episodes to the currently loaded video files using EpisodeMatcher.
     */
    private void applyRecipeToLoadedVideos(TrimRecipe recipe) {
        EpisodeMatcher matcher = new EpisodeMatcher();
        int matchedCount = 0;

        for (VideoItem vi : fileListView.getItems()) {
            File file = vi.getFile();
            try {
                double duration = VolumeAnalyzer.getVideoDuration(file.getAbsolutePath());
                var matchOpt = matcher.match(file, duration, recipe.getEpisodes(), recipe.getSeries());

                if (matchOpt.isPresent()) {
                    EpisodeTrim matchedEp = matchOpt.get();

                    double introStart = matchedEp.getIntroStart() != null ? matchedEp.getIntroStart() : -1;
                    double introEnd = matchedEp.getIntroEnd() != null ? matchedEp.getIntroEnd() : -1;
                    double outroStart = matchedEp.getOutroStart() != null ? matchedEp.getOutroStart() : -1;
                    double outroEnd = matchedEp.getOutroEnd() != null ? matchedEp.getOutroEnd() : -1;

                    double trimStart = (introEnd != -1) ? introEnd : 0;
                    double trimEnd = (outroStart != -1) ? outroStart : duration;

                    VolumeAnalyzer.IntroOutroResult result = new VolumeAnalyzer.IntroOutroResult(
                            introStart, introEnd, outroStart, outroEnd, trimStart, trimEnd, duration
                    );

                    detectionResults.put(file, result);
                    inspector.getItems().add(file.getName() + ": Matched Ep " + matchedEp.getEp());
                    matchedCount++;

                    if (vi.equals(fileListView.getSelectionModel().getSelectedItem())) {
                        applyDetectionResult(result);
                    }
                }
            } catch (Exception ex) {
                logger.error("Error matching file: {}", file.getName(), ex);
            }
        }

        infoLabel.setText(String.format("TrimDB recipe applied: Matched %d/%d files.", matchedCount, fileListView.getItems().size()));
        currentMethod = TrimMethod.AUDIO_ANALYZER;
        methodGroup.selectToggle(btnAudio);
    }

    @FXML
    private void handleExportRecipe() {
        Map<File, VolumeAnalyzer.IntroOutroResult> exportData = new java.util.HashMap<>(detectionResults);

        // Fallback: If empty, use the current manual trim on the active video
        if (exportData.isEmpty()) {
            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            double duration = getCurrentVideoDuration();
            if (selectedVi != null && duration > 0) {
                double start = timelineControl.getStartMarker();
                double end = timelineControl.getEndMarker();
                if (end == 0) end = duration;
                
                VolumeAnalyzer.IntroOutroResult mockResult = new VolumeAnalyzer.IntroOutroResult(
                    0, start, end, duration, start, end, duration
                );
                exportData.put(selectedVi.getFile(), mockResult);
            }
        }

        if (exportData.isEmpty()) {
            infoLabel.setText("No analysis results or active video to export.");
            return;
        }

        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource("/io/github/taylan1477/massvideocutter/export_dialog.fxml"));
            Parent root = loader.load();
            
            ExportDialogController controller = loader.getController();
            controller.initData(exportData);

            Stage stage = new Stage();
            stage.setTitle("Export Trim Recipe");
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setScene(new Scene(root));
            stage.setResizable(false);
            
            // Set dark theme
            stage.getScene().getStylesheets().add(Objects.requireNonNull(getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css")).toExternalForm());
            
            stage.showAndWait();

            if (controller.isConfirmed()) {
                TrimRecipe recipe = controller.getRecipe();
                
                FileChooser fileChooser = new FileChooser();
                fileChooser.setTitle("Save Trim Recipe");
                if (lastRecipeDirectory != null && lastRecipeDirectory.exists()) {
                    fileChooser.setInitialDirectory(lastRecipeDirectory);
                }
                fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Trim Recipe (*.trimrecipe)", "*.trimrecipe"));
                fileChooser.setInitialFileName(recipe.getSeries().replaceAll("[^a-zA-Z0-9.-]", "_") + ".trimrecipe");
                
                File dest = fileChooser.showSaveDialog(fileListView.getScene().getWindow());
                if (dest != null) {
                    lastRecipeDirectory = dest.getParentFile();
                    RecipeManager manager = new RecipeManager();
                    manager.exportRecipe(dest, recipe);
                    infoLabel.setText("Recipe exported successfully!");
                }

                // Also upload to TrimDB if requested
                if (controller.isUploadRequested()) {
                    try {
                        TrimDbApiClient apiClient = new TrimDbApiClient();
                        TrimRecipe uploaded = apiClient.uploadRecipe(recipe);
                        if (uploaded != null) {
                            infoLabel.setText(infoLabel.getText() + " Also uploaded to TrimDB!");
                        } else {
                            infoLabel.setText(infoLabel.getText() + " (TrimDB upload failed)");
                        }
                    } catch (Exception uploadEx) {
                        logger.error("Failed to upload recipe to TrimDB", uploadEx);
                        infoLabel.setText(infoLabel.getText() + " (TrimDB upload error)");
                    }
                }
            }
        } catch (Exception e) {
            logger.error("Failed to export recipe", e);
            infoLabel.setText("Error exporting recipe.");
        }
    }

    @FXML
    private void handleImportRecipe() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Open Trim Recipe");
        if (lastRecipeDirectory != null && lastRecipeDirectory.exists()) {
            fileChooser.setInitialDirectory(lastRecipeDirectory);
        }
        fileChooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Trim Recipe (*.trimrecipe)", "*.trimrecipe"),
                new FileChooser.ExtensionFilter("JSON Files (*.json)", "*.json")
        );

        File source = fileChooser.showOpenDialog(fileListView.getScene().getWindow());
        if (source != null) {
            lastRecipeDirectory = source.getParentFile();
            try {
                RecipeManager manager = new RecipeManager();
                TrimRecipe recipe = manager.importRecipe(source);
                EpisodeMatcher matcher = new EpisodeMatcher();
                
                int matchedCount = 0;
                
                for (VideoItem vi : fileListView.getItems()) {
                    File file = vi.getFile();
                    try {
                        double duration = VolumeAnalyzer.getVideoDuration(file.getAbsolutePath());
                        var matchOpt = matcher.match(file, duration, recipe.getEpisodes(), recipe.getSeries());
                        
                        if (matchOpt.isPresent()) {
                            EpisodeTrim matchedEp = matchOpt.get();
                            
                            // Convert back to IntroOutroResult format for detectionResults
                            double introStart = matchedEp.getIntroStart() != null ? matchedEp.getIntroStart() : -1;
                            double introEnd = matchedEp.getIntroEnd() != null ? matchedEp.getIntroEnd() : -1;
                            double outroStart = matchedEp.getOutroStart() != null ? matchedEp.getOutroStart() : -1;
                            double outroEnd = matchedEp.getOutroEnd() != null ? matchedEp.getOutroEnd() : -1;
                            
                            double trimStart = (introEnd != -1) ? introEnd : 0;
                            double trimEnd = (outroStart != -1) ? outroStart : duration;
                            
                            VolumeAnalyzer.IntroOutroResult result = new VolumeAnalyzer.IntroOutroResult(
                                introStart, introEnd, outroStart, outroEnd, trimStart, trimEnd, duration
                            );
                            
                            detectionResults.put(file, result);
                            inspector.getItems().add(file.getName() + ": Matched Ep " + matchedEp.getEp());
                            matchedCount++;
                            
                            // If this is the currently selected file, apply the new result immediately
                            if (vi.equals(fileListView.getSelectionModel().getSelectedItem())) {
                                applyDetectionResult(result);
                            }
                        }
                    } catch (Exception ex) {
                        logger.error("Error matching file: {}", file.getName(), ex);
                    }
                }
                
                infoLabel.setText(String.format("Imported recipe: Matched %d/%d files.", matchedCount, fileListView.getItems().size()));
                currentMethod = TrimMethod.AUDIO_ANALYZER; // Switch to audio analyzer mode to view results
                methodGroup.selectToggle(btnAudio);
                
            } catch (Exception e) {
                logger.error("Failed to import recipe", e);
                infoLabel.setText("Error importing recipe.");
            }
        }
    }
}
