package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.trimdb.RecipeManager;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.ProcessState;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import io.github.taylan1477.massvideocutter.model.VideoItem;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import io.github.taylan1477.massvideocutter.util.VideoFormats;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Coordinates the file ListView, activity inspector, drag-and-drop import, and context menu actions.
 */
public class FileListCoordinator {

    private static final Logger logger = LoggerFactory.getLogger(FileListCoordinator.class);

    private final ListView<VideoItem> fileListView;
    private final ComboBox<String> statusFilterCombo;
    private final ListView<String> inspector;
    private final Label infoLabel;
    private final Label startTimeLabel;
    private final Label endTimeLabel;
    private final TimelineControl timelineControl;
    private final TrimStateStore stateStore;
    private final PlaybackPreviewController previewController;
    private final Supplier<File> lastRecipeDirectorySupplier;
    private final java.util.function.Consumer<File> lastRecipeDirectoryConsumer;

    private final ObservableList<VideoItem> masterItems = FXCollections.observableArrayList();
    private final FilteredList<VideoItem> filteredItems = new FilteredList<>(masterItems, item -> true);

    public FileListCoordinator(
            ListView<VideoItem> fileListView,
            ComboBox<String> statusFilterCombo,
            ListView<String> inspector,
            Label infoLabel,
            Label startTimeLabel,
            Label endTimeLabel,
            TimelineControl timelineControl,
            TrimStateStore stateStore,
            PlaybackPreviewController previewController,
            Supplier<File> lastRecipeDirectorySupplier,
            java.util.function.Consumer<File> lastRecipeDirectoryConsumer) {
        this.fileListView = fileListView;
        this.statusFilterCombo = statusFilterCombo;
        this.inspector = inspector;
        this.infoLabel = infoLabel;
        this.startTimeLabel = startTimeLabel;
        this.endTimeLabel = endTimeLabel;
        this.timelineControl = timelineControl;
        this.stateStore = stateStore;
        this.previewController = previewController;
        this.lastRecipeDirectorySupplier = lastRecipeDirectorySupplier;
        this.lastRecipeDirectoryConsumer = lastRecipeDirectoryConsumer;
    }

    public void initialize() {
        fileListView.setItems(filteredItems);
        setupStatusFilter();
        setupFileListView();
        setupInspector();
        setupDragAndDrop();
    }

    public void refreshFilter() {
        applyStatusPredicate(statusFilterCombo != null ? statusFilterCombo.getValue() : "All");
    }

    private void setupStatusFilter() {
        if (statusFilterCombo == null) {
            return;
        }
        statusFilterCombo.getItems().setAll("All", "Pending", "Success", "Error");
        statusFilterCombo.setValue("All");
        statusFilterCombo.valueProperty().addListener((obs, oldVal, newVal) -> applyStatusPredicate(newVal));
    }

    private void applyStatusPredicate(String filterLabel) {
        if (filterLabel == null || "All".equalsIgnoreCase(filterLabel)) {
            filteredItems.setPredicate(item -> true);
        } else if ("Pending".equalsIgnoreCase(filterLabel)) {
            filteredItems.setPredicate(item -> item.getState() == ProcessState.PENDING);
        } else if ("Success".equalsIgnoreCase(filterLabel)) {
            filteredItems.setPredicate(item -> item.getState() == ProcessState.SUCCESS);
        } else if ("Error".equalsIgnoreCase(filterLabel)) {
            filteredItems.setPredicate(item -> item.getState() == ProcessState.ERROR);
        }
    }

    public VideoItem findVideoItem(File file) {
        if (file == null) return null;
        for (VideoItem item : masterItems) {
            if (item.getFile().equals(file)) return item;
        }
        return null;
    }

    public void removeSelectedFile() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi != null) {
            stateStore.remove(selectedVi.getFile());
            masterItems.remove(selectedVi);
            infoLabel.setText("Removed: " + selectedVi.getName());
            logger.debug("Removed file: {}", selectedVi.getName());

            if (masterItems.isEmpty()) {
                previewController.disposePlayer();
            }
        }
    }

    public void handleImportFiles(Window owner) {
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

        List<File> selectedFiles = fileChooser.showOpenMultipleDialog(owner != null ? owner : new Stage());
        if (selectedFiles != null && !selectedFiles.isEmpty()) {
            AppSettings.getInstance().setLastOpenedDirectory(selectedFiles.get(0).getParentFile().getAbsolutePath());
            AppSettings.getInstance().save();

            for (File file : selectedFiles) {
                if (findVideoItem(file) == null) {
                    masterItems.add(new VideoItem(file));
                }
            }

            if (!fileListView.getItems().isEmpty()) {
                fileListView.getSelectionModel().select(0);
            }

            infoLabel.setText(selectedFiles.size() + " file(s) added");
        }
    }

    public void saveCurrentTrimToMemory() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        if (selectedVi == null) return;
        saveCurrentTrimForFile(selectedVi.getFile());
    }

    public void saveCurrentTrimForFile(File file) {
        if (file == null) return;
        double start = timelineControl.getStartMarker();
        double end = timelineControl.getEndMarker();
        double duration = previewController.getCurrentVideoDuration();
        stateStore.saveManualTrim(file, start, end, duration);
    }

    public void applyCurrentTrimToAll() {
        VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
        double selectedDuration = previewController.getCurrentVideoDuration();
        if (selectedVi == null || selectedDuration <= 0) {
            infoLabel.setText("Please select a video first.");
            return;
        }

        double start = timelineControl.getStartMarker();
        double end = timelineControl.getEndMarker();
        List<File> files = fileListView.getItems().stream().map(VideoItem::getFile).collect(Collectors.toList());
        int count = stateStore.applyToAll(files, start, end, selectedVi.getFile(), selectedDuration);

        String msg = String.format("\uD83D\uDCCB Applied [%s \u2013 %s] to %d file(s)",
                PlaybackPreviewController.formatTime(start),
                PlaybackPreviewController.formatTime(end),
                count);
        inspector.getItems().add(msg);
        infoLabel.setText("Settings applied to " + count + " file(s)");
    }

    private void setupFileListView() {
        fileListView.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        fileListView.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.DELETE || event.getCode() == KeyCode.Q) {
                var selected = new ArrayList<>(fileListView.getSelectionModel().getSelectedItems());
                if (!selected.isEmpty()) {
                    selected.forEach(vi -> stateStore.remove(vi.getFile()));
                    masterItems.removeAll(selected);
                    infoLabel.setText("Removed " + selected.size() + " files");
                }
                event.consume();
            }
        });

        fileListView.setCellFactory(param -> new VideoItemListCell());

        fileListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVi, newVi) -> {
            if (oldVi != null) {
                saveCurrentTrimForFile(oldVi.getFile());
            }
            if (newVi != null) {
                previewController.playVideo(newVi.getFile());
            }
        });
    }

    private void setupInspector() {
        inspector.setCellFactory(param -> new ListCell<>() {
            private final Label label = new Label();
            {
                label.setWrapText(true);
                label.getStyleClass().add("inspector-label");
                label.prefWidthProperty().bind(inspector.widthProperty().subtract(24));
                label.maxWidthProperty().bind(inspector.widthProperty().subtract(24));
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
                    setMinHeight(Region.USE_COMPUTED_SIZE);
                    setPrefHeight(Region.USE_COMPUTED_SIZE);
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
                    if (VideoFormats.isVideoFile(file) && findVideoItem(file) == null) {
                        masterItems.add(new VideoItem(file));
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

    private class VideoItemListCell extends ListCell<VideoItem> {
        private final HBox root = new HBox(8);
        private final Label nameLabel = new Label();
        private final Label stateLabel = new Label();

        VideoItemListCell() {
            root.setAlignment(Pos.CENTER_LEFT);
            root.getChildren().addAll(stateLabel, nameLabel);
            root.prefWidthProperty().bind(fileListView.widthProperty().subtract(24));
            root.maxWidthProperty().bind(fileListView.widthProperty().subtract(24));
            nameLabel.setMinWidth(0);
            nameLabel.setMaxWidth(Double.MAX_VALUE);
            nameLabel.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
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
                setContextMenu(buildContextMenu(vi));
            }
        }

        private ContextMenu buildContextMenu(VideoItem vi) {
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
                sel.forEach(v -> stateStore.remove(v.getFile()));
                masterItems.removeAll(sel);
                infoLabel.setText("Removed " + sel.size() + " files");
            });

            MenuItem openLocItem = new MenuItem("Open File Location");
            openLocItem.setOnAction(e -> {
                try {
                    Desktop.getDesktop().open(vi.getFile().getParentFile());
                } catch (Exception ex) {
                    logger.error("Failed to open file location", ex);
                }
            });

            MenuItem applyToAllItem = new MenuItem("\uD83D\uDCCB Apply trim settings to all");
            applyToAllItem.setOnAction(e -> applyCurrentTrimToAll());

            MenuItem resetItem = new MenuItem("\u21BA Reset Markers (0 to Max)");
            resetItem.setOnAction(e -> handleResetMarkers(vi));

            MenuItem copyPathItem = new MenuItem("\uD83D\uDCCB Copy File Path");
            copyPathItem.setOnAction(e -> {
                ClipboardContent content = new ClipboardContent();
                content.putString(vi.getFile().getAbsolutePath());
                Clipboard.getSystemClipboard().setContent(content);
                infoLabel.setText("Path copied to clipboard.");
            });

            MenuItem renameItem = new MenuItem("\u270F Rename Source File");
            renameItem.setOnAction(e -> handleRenameFile(vi));

            MenuItem exportSingleItem = new MenuItem("\uD83D\uDCE4 Export Only This Trim");
            exportSingleItem.setOnAction(e -> handleExportSingle(vi));

            contextMenu.getItems().addAll(
                    checkItem, checkAllItem, uncheckAllItem,
                    new SeparatorMenuItem(),
                    deleteItem,
                    new SeparatorMenuItem(),
                    renameItem,
                    new SeparatorMenuItem(),
                    applyToAllItem, resetItem, exportSingleItem,
                    new SeparatorMenuItem(),
                    copyPathItem, openLocItem
            );
            return contextMenu;
        }

        private void handleResetMarkers(VideoItem vi) {
            List<VideoItem> targetItems = fileListView.getItems().stream()
                    .filter(VideoItem::isSelected)
                    .collect(Collectors.toList());

            if (targetItems.isEmpty() || !targetItems.contains(vi)) {
                targetItems = Collections.singletonList(vi);
            }

            for (VideoItem item : targetItems) {
                stateStore.remove(item.getFile());
                item.setState(ProcessState.PENDING);
            }

            VideoItem currentVi = fileListView.getSelectionModel().getSelectedItem();
            double currentDuration = previewController.getCurrentVideoDuration();
            if (targetItems.contains(currentVi) && currentDuration > 0) {
                timelineControl.setStartMarker(0);
                timelineControl.setEndMarker(currentDuration);
                startTimeLabel.setText("START: 00:00");
                endTimeLabel.setText("END: " + PlaybackPreviewController.formatTime(currentDuration));
            }

            fileListView.refresh();
            infoLabel.setText(targetItems.size() == 1
                    ? "Markers reset for: " + targetItems.get(0).getName()
                    : "Markers reset for " + targetItems.size() + " video(s)");
        }

        private void handleRenameFile(VideoItem vi) {
            TextInputDialog dialog = new TextInputDialog(vi.getName());
            dialog.setTitle("Rename File");
            dialog.setHeaderText("Rename: " + vi.getName());
            dialog.setContentText("New Name:");
            dialog.getDialogPane().getStylesheets().add(
                    getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css").toExternalForm());

            dialog.showAndWait().ifPresent(newName -> {
                String trimmedName = newName != null ? newName.trim() : "";
                if (trimmedName.isEmpty() || trimmedName.equals(vi.getName())) return;
                if (trimmedName.contains("/") || trimmedName.contains("\\") || trimmedName.contains("..")) {
                    infoLabel.setText("Error: Invalid filename.");
                    return;
                }

                File newFile = new File(vi.getFile().getParentFile(), trimmedName);
                if (newFile.exists()) {
                    infoLabel.setText("Error: A file with that name already exists.");
                    return;
                }

                boolean wasActive = vi.equals(fileListView.getSelectionModel().getSelectedItem());
                if (wasActive) {
                    previewController.disposePlayer();
                }

                File oldFile = vi.getFile();
                if (oldFile.renameTo(newFile)) {
                    stateStore.rename(oldFile, newFile);
                    vi.setFile(newFile);
                    updateItemVisual(vi);
                    if (wasActive) {
                        previewController.playVideo(newFile);
                    }
                    infoLabel.setText("File renamed successfully.");
                } else {
                    infoLabel.setText("Error: Rename failed. File might be in use.");
                }
            });
        }

        private void handleExportSingle(VideoItem vi) {
            File file = vi.getFile();
            double duration = 0;
            double start = 0;
            double end = 0;

            if (vi.equals(fileListView.getSelectionModel().getSelectedItem()) && previewController.getCurrentVideoDuration() > 0) {
                duration = previewController.getCurrentVideoDuration();
                start = timelineControl.getStartMarker();
                end = timelineControl.getEndMarker();
            } else {
                var res = stateStore.get(file);
                if (res != null) {
                    duration = res.videoDuration;
                    start = res.recommendedTrimStart;
                    end = res.recommendedTrimEnd;
                }
            }

            if (duration == 0) {
                try {
                    duration = VolumeAnalyzer.getVideoDuration(file.getAbsolutePath());
                } catch (Exception ignored) {}
            }

            TrimRecipe recipe = stateStore.buildSingleRecipe(file, start, end, duration);

            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Export Single Trim Recipe");
            fileChooser.setInitialFileName(file.getName().replaceAll("\\.[^.]+$", "") + ".trimrecipe");
            File lastDir = lastRecipeDirectorySupplier.get();
            if (lastDir != null && lastDir.exists()) {
                fileChooser.setInitialDirectory(lastDir);
            }

            File dest = fileChooser.showSaveDialog(fileListView.getScene().getWindow());
            if (dest != null) {
                lastRecipeDirectoryConsumer.accept(dest.getParentFile());
                try {
                    new RecipeManager().exportRecipe(dest, recipe);
                    infoLabel.setText("Single recipe exported!");
                } catch (Exception ex) {
                    logger.error("Failed single export", ex);
                }
            }
        }

        private void updateItemVisual(VideoItem vi) {
            if (vi == null) return;
            nameLabel.setText(vi.getName());

            String tooltipText = vi.getName();
            getStyleClass().removeAll("list-cell-checked", "list-cell-success", "list-cell-error", "list-cell-processing");
            stateLabel.setText("");

            switch (vi.getState()) {
                case PROCESSING -> getStyleClass().add("list-cell-processing");
                case SUCCESS -> getStyleClass().add("list-cell-success");
                case ERROR -> {
                    getStyleClass().add("list-cell-error");
                    if (vi.getErrorMessage() != null) {
                        tooltipText += "\nError: " + vi.getErrorMessage();
                    }
                }
                default -> {}
            }

            setTooltip(new Tooltip(tooltipText));

            if (vi.isSelected()) {
                if (!getStyleClass().contains("list-cell-checked")) {
                    getStyleClass().add("list-cell-checked");
                }
            } else {
                getStyleClass().remove("list-cell-checked");
            }
        }
    }
}
