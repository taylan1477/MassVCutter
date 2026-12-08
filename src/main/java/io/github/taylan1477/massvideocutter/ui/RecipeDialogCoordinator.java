package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.TrimMethod;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.trimdb.RecipeApplicationService;
import io.github.taylan1477.massvideocutter.core.trimdb.RecipeManager;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import io.github.taylan1477.massvideocutter.model.VideoItem;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Handles TrimRecipe import/export dialogs and TrimDB online browser integration.
 */
public class RecipeDialogCoordinator {

    private static final Logger logger = LoggerFactory.getLogger(RecipeDialogCoordinator.class);
    private static final String STYLE_CSS = "/io/github/taylan1477/massvideocutter/css/style.css";

    private final ListView<VideoItem> fileListView;
    private final ListView<String> inspector;
    private final Label infoLabel;
    private final TimelineControl timelineControl;
    private final ToggleGroup methodGroup;
    private final ToggleButton btnAudio;
    private final TrimStateStore stateStore;
    private final PlaybackPreviewController previewController;
    private final RecipeApplicationService recipeApplicationService;

    private File lastRecipeDirectory = new File(System.getProperty("user.home"), "Desktop");

    public RecipeDialogCoordinator(
            ListView<VideoItem> fileListView,
            ListView<String> inspector,
            Label infoLabel,
            TimelineControl timelineControl,
            ToggleGroup methodGroup,
            ToggleButton btnAudio,
            TrimStateStore stateStore,
            PlaybackPreviewController previewController) {
        this(fileListView, inspector, infoLabel, timelineControl, methodGroup, btnAudio,
                stateStore, previewController, new RecipeApplicationService());
    }

    public RecipeDialogCoordinator(
            ListView<VideoItem> fileListView,
            ListView<String> inspector,
            Label infoLabel,
            TimelineControl timelineControl,
            ToggleGroup methodGroup,
            ToggleButton btnAudio,
            TrimStateStore stateStore,
            PlaybackPreviewController previewController,
            RecipeApplicationService recipeApplicationService) {
        this.fileListView = fileListView;
        this.inspector = inspector;
        this.infoLabel = infoLabel;
        this.timelineControl = timelineControl;
        this.methodGroup = methodGroup;
        this.btnAudio = btnAudio;
        this.stateStore = stateStore;
        this.previewController = previewController;
        this.recipeApplicationService = recipeApplicationService;
    }

    public File getLastRecipeDirectory() {
        return lastRecipeDirectory;
    }

    public void setLastRecipeDirectory(File dir) {
        if (dir != null) {
            this.lastRecipeDirectory = dir;
        }
    }

    public void openBrowseTrimDb(Window owner, Consumer<TrimMethod> methodUpdater) {
        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource(
                    "/io/github/taylan1477/massvideocutter/trimdb_browser.fxml"));
            Parent root = loader.load();

            TrimDbBrowserController controller = loader.getController();

            Stage stage = new Stage();
            stage.setTitle("TrimDB Browser");
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.initOwner(owner);
            stage.setScene(new Scene(root));
            stage.setResizable(true);
            stage.getScene().getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());
            stage.showAndWait();

            if (controller.isApplied() && controller.getSelectedRecipe() != null) {
                applyRecipeToLoadedVideos(controller.getSelectedRecipe(), "TrimDB recipe applied", methodUpdater);
            }
        } catch (Exception e) {
            logger.error("Failed to open TrimDB Browser", e);
            infoLabel.setText("Error opening TrimDB Browser.");
        }
    }

    public void openExportRecipe() {
        Map<File, VolumeAnalyzer.IntroOutroResult> exportData = stateStore.snapshot();

        if (exportData.isEmpty()) {
            VideoItem selectedVi = fileListView.getSelectionModel().getSelectedItem();
            double duration = previewController.getCurrentVideoDuration();
            if (selectedVi != null && duration > 0) {
                double start = timelineControl.getStartMarker();
                double end = timelineControl.getEndMarker();
                if (end == 0) end = duration;
                exportData.put(selectedVi.getFile(),
                        new VolumeAnalyzer.IntroOutroResult(0, start, end, duration, start, end, duration));
            }
        }

        if (exportData.isEmpty()) {
            infoLabel.setText("No analysis results or active video to export.");
            return;
        }

        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource(
                    "/io/github/taylan1477/massvideocutter/export_dialog.fxml"));
            Parent root = loader.load();

            ExportDialogController controller = loader.getController();
            controller.initData(exportData);

            Stage stage = new Stage();
            stage.setTitle("Export Trim Recipe");
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setScene(new Scene(root));
            stage.setResizable(false);
            stage.getScene().getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());
            stage.showAndWait();

            if (controller.isConfirmed()) {
                TrimRecipe recipe = controller.getRecipe();

                FileChooser fileChooser = new FileChooser();
                fileChooser.setTitle("Save Trim Recipe");
                if (lastRecipeDirectory != null && lastRecipeDirectory.exists()) {
                    fileChooser.setInitialDirectory(lastRecipeDirectory);
                }
                fileChooser.getExtensionFilters().add(
                        new FileChooser.ExtensionFilter("Trim Recipe (*.trimrecipe)", "*.trimrecipe"));
                fileChooser.setInitialFileName(recipe.getSeries().replaceAll("[^a-zA-Z0-9.-]", "_") + ".trimrecipe");

                File dest = fileChooser.showSaveDialog(fileListView.getScene().getWindow());
                if (dest != null) {
                    lastRecipeDirectory = dest.getParentFile();
                    new RecipeManager().exportRecipe(dest, recipe);
                    infoLabel.setText("Recipe exported successfully!");
                }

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

    public void openImportRecipe(Consumer<TrimMethod> methodUpdater) {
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
                TrimRecipe recipe = new RecipeManager().importRecipe(source);
                applyRecipeToLoadedVideos(recipe, "Imported recipe", methodUpdater);
            } catch (Exception e) {
                logger.error("Failed to import recipe", e);
                infoLabel.setText("Error importing recipe.");
            }
        }
    }

    private void applyRecipeToLoadedVideos(TrimRecipe recipe, String prefix, Consumer<TrimMethod> methodUpdater) {
        List<File> files = fileListView.getItems().stream()
                .map(VideoItem::getFile)
                .collect(Collectors.toList());

        RecipeApplicationService.ApplySummary summary = recipeApplicationService.applyRecipe(
                recipe,
                files,
                file -> VolumeAnalyzer.getVideoDuration(file.getAbsolutePath()),
                stateStore
        );

        VideoItem selected = fileListView.getSelectionModel().getSelectedItem();
        for (RecipeApplicationService.MatchedVideo mv : summary.matches()) {
            inspector.getItems().add(mv.file().getName() + ": Matched Ep " + mv.episode().getEp());
            if (selected != null && mv.file().equals(selected.getFile())) {
                previewController.applyDetectionResult(mv.result());
            }
        }

        for (String err : summary.errors()) {
            logger.error("Error matching file: {}", err);
        }

        infoLabel.setText(String.format("%s: Matched %d/%d files.", prefix, summary.matchedCount(), summary.totalFiles()));
        methodUpdater.accept(TrimMethod.AUDIO_ANALYZER);
        methodGroup.selectToggle(btnAudio);
    }
}
