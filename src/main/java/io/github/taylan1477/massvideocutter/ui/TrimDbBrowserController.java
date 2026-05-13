package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Controller for the TrimDB Browser dialog.
 * Allows users to search, preview, download, rate and report trim recipes.
 */
public class TrimDbBrowserController {

    private static final Logger logger = LoggerFactory.getLogger(TrimDbBrowserController.class);

    @FXML private TextField searchField;
    @FXML private Button searchButton;
    @FXML private Label statusLabel;
    @FXML private ListView<TrimRecipe> resultsListView;
    @FXML private ProgressIndicator loadingIndicator;
    @FXML private Button applyButton;
    @FXML private Button rateButton;
    @FXML private Button reportButton;

    private final TrimDbApiClient apiClient = new TrimDbApiClient();
    private TrimRecipe selectedRecipe;

    @FXML
    private void initialize() {
        resultsListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(TrimRecipe recipe, boolean empty) {
                super.updateItem(recipe, empty);
                if (empty || recipe == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    VBox box = new VBox(2);
                    box.setStyle("-fx-padding: 6;");

                    Label titleLabel = new Label("📺 " + recipe.getSeries());
                    titleLabel.getStyleClass().add("recipe-title");

                    String desc = recipe.getDescription() != null ? recipe.getDescription() : "";
                    String contributor = recipe.getContributor() != null ? recipe.getContributor() : "Anonymous";

                    // Build rating and download info
                    String ratingStr = recipe.getRatingCount() > 0
                            ? String.format("⭐ %.1f (%d)", recipe.getAverageRating(), recipe.getRatingCount())
                            : "⭐ No ratings";
                    String dlStr = "📥 " + recipe.getDownloadCount();

                    Label detailLabel = new Label(
                            String.format("By: %s  |  Eps: %d  |  %s  %s  |  %s",
                                    contributor, recipe.getEpisodeCount(), ratingStr, dlStr, desc)
                    );
                    detailLabel.getStyleClass().add("recipe-detail");

                    box.getChildren().addAll(titleLabel, detailLabel);
                    setGraphic(box);
                }
            }
        });

        // Enable/disable buttons based on selection
        resultsListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            selectedRecipe = newVal;
            boolean hasSelection = newVal != null;
            applyButton.setDisable(!hasSelection);
            rateButton.setDisable(!hasSelection);
            reportButton.setDisable(!hasSelection);
        });

        searchField.setOnAction(e -> handleSearch());
    }

    @FXML
    private void handleSearch() {
        String query = searchField.getText().trim();

        searchButton.setDisable(true);
        loadingIndicator.setVisible(true);
        statusLabel.setText("Searching...");
        resultsListView.getItems().clear();

        Task<List<TrimRecipe>> searchTask = new Task<>() {
            @Override
            protected List<TrimRecipe> call() throws Exception {
                return apiClient.searchRecipes(query.isEmpty() ? null : query);
            }
        };

        searchTask.setOnSucceeded(e -> {
            List<TrimRecipe> results = searchTask.getValue();
            loadingIndicator.setVisible(false);
            searchButton.setDisable(false);

            if (results.isEmpty()) {
                statusLabel.setText("No recipes found" + (query.isEmpty() ? "." : " for \"" + query + "\"."));
            } else {
                statusLabel.setText(results.size() + " recipe(s) found.");
                resultsListView.getItems().addAll(results);
            }
        });

        searchTask.setOnFailed(e -> {
            loadingIndicator.setVisible(false);
            searchButton.setDisable(false);
            Throwable ex = searchTask.getException();
            logger.error("TrimDB search failed", ex);

            if (ex != null && ex.getMessage() != null && ex.getMessage().contains("Connection refused")) {
                statusLabel.setText("⚠ Cannot connect to TrimDB server. Is it running?");
            } else {
                statusLabel.setText("⚠ Search failed: " + (ex != null ? ex.getMessage() : "Unknown error"));
            }
        });

        new Thread(searchTask, "trimdb-search").start();
    }

    @FXML
    private void handleRate() {
        if (selectedRecipe == null || selectedRecipe.getId() == null) {
            statusLabel.setText("⚠ Cannot rate: recipe has no server ID.");
            return;
        }

        // Simple dialog: ask for 1-5 stars
        ChoiceDialog<Integer> dialog = new ChoiceDialog<>(5, 1, 2, 3, 4, 5);
        dialog.setTitle("Rate Recipe");
        dialog.setHeaderText("Rate \"" + selectedRecipe.getSeries() + "\"");
        dialog.setContentText("Your rating (1 = poor, 5 = excellent):");
        dialog.getDialogPane().getStylesheets().add(
                getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css").toExternalForm());

        dialog.showAndWait().ifPresent(score -> {
            long id = selectedRecipe.getId();
            new Thread(() -> {
                try {
                    apiClient.rateRecipe(id, score);
                    Platform.runLater(() -> statusLabel.setText("✓ Rated " + score + " stars — thank you!"));
                } catch (Exception ex) {
                    logger.error("TrimDB rate failed", ex);
                    Platform.runLater(() -> statusLabel.setText("⚠ Rating failed: " + ex.getMessage()));
                }
            }, "trimdb-rate").start();
        });
    }

    @FXML
    private void handleReport() {
        if (selectedRecipe == null || selectedRecipe.getId() == null) {
            statusLabel.setText("⚠ Cannot report: recipe has no server ID.");
            return;
        }

        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Report \"" + selectedRecipe.getSeries() + "\" as having incorrect timings?",
                ButtonType.YES, ButtonType.NO);
        confirm.setTitle("Report Recipe");
        confirm.setHeaderText(null);
        confirm.getDialogPane().getStylesheets().add(
                getClass().getResource("/io/github/taylan1477/massvideocutter/css/style.css").toExternalForm());

        confirm.showAndWait().filter(btn -> btn == ButtonType.YES).ifPresent(btn -> {
            long id = selectedRecipe.getId();
            new Thread(() -> {
                try {
                    apiClient.reportRecipe(id);
                    Platform.runLater(() -> statusLabel.setText("✓ Recipe reported. Thank you for the feedback!"));
                } catch (Exception ex) {
                    logger.error("TrimDB report failed", ex);
                    Platform.runLater(() -> statusLabel.setText("⚠ Report failed: " + ex.getMessage()));
                }
            }, "trimdb-report").start();
        });
    }

    public TrimRecipe getSelectedRecipe() {
        return selectedRecipe;
    }

    private boolean applied = false;

    @FXML
    private void handleApply() {
        if (selectedRecipe != null) {
            // Fire-and-forget: increment download counter on server
            if (selectedRecipe.getId() != null) {
                apiClient.incrementDownload(selectedRecipe.getId());
            }
            applied = true;
            closeDialog();
        }
    }

    public boolean isApplied() {
        return applied;
    }

    @FXML
    private void handleClose() {
        applied = false;
        closeDialog();
    }

    private void closeDialog() {
        Stage stage = (Stage) searchField.getScene().getWindow();
        stage.close();
    }
}
