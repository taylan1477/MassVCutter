package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * Controller for the TrimDB Browser dialog.
 * Allows users to browse popular recipes, search, inspect episode details & comments, rate, report, and apply.
 */
public class TrimDbBrowserController {

    private static final Logger logger = LoggerFactory.getLogger(TrimDbBrowserController.class);
    private static final String STYLE_CSS = "/io/github/taylan1477/massvideocutter/css/style.css";

    @FXML private TextField searchField;
    @FXML private Button searchButton;
    @FXML private Label statusLabel;
    @FXML private Label serverStatusLabel;
    @FXML private ListView<TrimRecipe> resultsListView;
    @FXML private ProgressIndicator loadingIndicator;
    @FXML private Button detailsButton;
    @FXML private Button applyButton;
    @FXML private Button rateButton;
    @FXML private Button reportButton;

    private final TrimDbApiClient apiClient = new TrimDbApiClient();
    private TrimRecipe selectedRecipe;
    private boolean applied = false;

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

                    Label titleLabel = new Label("\uD83D\uDCFA " + recipe.getSeries() + " (v" + recipe.getVersion() + ")");
                    titleLabel.getStyleClass().add("recipe-title");

                    String desc = recipe.getDescription() != null ? recipe.getDescription() : "";
                    String contributor = recipe.getContributor() != null ? recipe.getContributor() : "Anonymous";
                    String ratingStr = recipe.getRatingCount() > 0
                            ? String.format("\u2B50 %.1f (%d)", recipe.getAverageRating(), recipe.getRatingCount())
                            : "\u2B50 No ratings";
                    String dlStr = "\uD83D\uDCE5 " + recipe.getDownloadCount();
                    String createdStr = formatCreatedDate(recipe.getCreated());
                    String createdSegment = createdStr.isEmpty() ? "" : "  |  \uD83D\uDCC5 " + createdStr;
                    String descSegment = desc.isBlank() ? "" : "  |  " + desc;

                    Label detailLabel = new Label(String.format("By: %s  |  Eps: %d  |  %s  %s%s%s",
                            contributor, recipe.getEpisodeCount(), ratingStr, dlStr, createdSegment, descSegment));
                    detailLabel.getStyleClass().add("recipe-detail");

                    box.getChildren().addAll(titleLabel, detailLabel);
                    setGraphic(box);
                }
            }
        });

        resultsListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            selectedRecipe = newVal;
            boolean hasSelection = newVal != null;
            if (detailsButton != null) detailsButton.setDisable(!hasSelection);
            applyButton.setDisable(!hasSelection);
            rateButton.setDisable(!hasSelection);
            reportButton.setDisable(!hasSelection);
        });

        searchField.setOnAction(e -> handleSearch());
        checkServerHealthAsync();
        loadPopularAsync();
    }

    private void checkServerHealthAsync() {
        if (serverStatusLabel == null) return;
        Thread worker = new Thread(() -> {
            boolean online = apiClient.checkHealth();
            Platform.runLater(() -> {
                if (online) {
                    serverStatusLabel.setText("\u25CF Server Online");
                    serverStatusLabel.setStyle("-fx-text-fill: #4CAF50;");
                } else {
                    serverStatusLabel.setText("\u25CF Server Offline");
                    serverStatusLabel.setStyle("-fx-text-fill: #FF5555;");
                }
            });
        }, "trimdb-health");
        worker.setDaemon(true);
        worker.start();
    }

    private void loadPopularAsync() {
        searchButton.setDisable(true);
        loadingIndicator.setVisible(true);
        statusLabel.setText("Loading popular recipes...");

        Task<List<TrimRecipe>> task = new Task<>() {
            @Override
            protected List<TrimRecipe> call() throws Exception {
                return apiClient.getPopularRecipes();
            }
        };

        task.setOnSucceeded(e -> {
            loadingIndicator.setVisible(false);
            searchButton.setDisable(false);
            List<TrimRecipe> results = task.getValue();
            resultsListView.getItems().setAll(results);
            statusLabel.setText(results.isEmpty()
                    ? "No recipes yet. Enter a search query or upload one!"
                    : "Showing " + results.size() + " popular recipe(s).");
        });

        task.setOnFailed(e -> {
            loadingIndicator.setVisible(false);
            searchButton.setDisable(false);
            statusLabel.setText(formatFriendlyError("Load failed", task.getException()));
        });

        Thread t = new Thread(task, "trimdb-popular");
        t.setDaemon(true);
        t.start();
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
            statusLabel.setText(formatFriendlyError("Search failed", ex));
        });

        new Thread(searchTask, "trimdb-search").start();
    }

    @FXML
    private void handleDetails() {
        if (selectedRecipe == null) return;

        Stage modal = new Stage();
        modal.setTitle("Recipe Details \u2014 " + selectedRecipe.getSeries());
        modal.initModality(Modality.APPLICATION_MODAL);
        modal.initOwner(searchField.getScene().getWindow());

        Label header = new Label(selectedRecipe.getSeries() + " (v" + selectedRecipe.getVersion() + ")");
        header.getStyleClass().add("settings-title");

        String createdStr = formatCreatedDate(selectedRecipe.getCreated());
        Label meta = new Label("Contributor: "
                + (selectedRecipe.getContributor() != null ? selectedRecipe.getContributor() : "Anonymous")
                + "  |  Episodes: " + selectedRecipe.getEpisodeCount()
                + (createdStr.isEmpty() ? "" : "  |  Created: " + createdStr));
        meta.getStyleClass().add("settings-hint");

        ListView<String> episodesList = new ListView<>();
        episodesList.setPrefHeight(170);
        if (selectedRecipe.getEpisodes() != null) {
            for (EpisodeTrim ep : selectedRecipe.getEpisodes()) {
                episodesList.getItems().add(String.format(
                        "Ep %d  |  Dur: %.1fs  |  Intro: %.1f-%.1fs  |  Outro: %.1f-%.1fs",
                        ep.getEp(),
                        ep.getDuration() != null ? ep.getDuration() : 0.0,
                        ep.getIntroStart() != null ? ep.getIntroStart() : 0.0,
                        ep.getIntroEnd() != null ? ep.getIntroEnd() : 0.0,
                        ep.getOutroStart() != null ? ep.getOutroStart() : 0.0,
                        ep.getOutroEnd() != null ? ep.getOutroEnd() : 0.0
                ));
            }
        }

        ListView<String> commentsList = new ListView<>();
        commentsList.setPrefHeight(130);
        commentsList.getItems().add("Loading comments...");

        TextField commentField = new TextField();
        commentField.setPromptText("Write a comment (requires sign-in)...");
        HBox.setHgrow(commentField, Priority.ALWAYS);
        Button postCommentBtn = new Button("Post");
        postCommentBtn.getStyleClass().add("action-button");

        if (selectedRecipe.getId() != null) {
            long recipeId = selectedRecipe.getId();
            Runnable reloadComments = () -> {
                Thread t = new Thread(() -> {
                    try {
                        List<TrimDbApiClient.RecipeComment> comments = apiClient.getComments(recipeId);
                        Platform.runLater(() -> {
                            commentsList.getItems().clear();
                            if (comments.isEmpty()) {
                                commentsList.getItems().add("No comments yet.");
                            } else {
                                comments.forEach(c -> commentsList.getItems().add(c.authorName() + ": " + c.body()));
                            }
                        });
                    } catch (Exception ex) {
                        Platform.runLater(() -> commentsList.getItems().setAll("Comments unavailable."));
                    }
                }, "trimdb-comments-load");
                t.setDaemon(true);
                t.start();
            };
            reloadComments.run();

            postCommentBtn.setOnAction(ev -> {
                String text = commentField.getText() != null ? commentField.getText().trim() : "";
                if (text.isEmpty()) return;
                postCommentBtn.setDisable(true);
                Thread t = new Thread(() -> {
                    try {
                        apiClient.addComment(recipeId, text);
                        Platform.runLater(() -> {
                            commentField.clear();
                            postCommentBtn.setDisable(false);
                            reloadComments.run();
                        });
                    } catch (Exception ex) {
                        Platform.runLater(() -> {
                            postCommentBtn.setDisable(false);
                            statusLabel.setText(formatFriendlyError("Comment failed", ex));
                        });
                    }
                }, "trimdb-comment-post");
                t.setDaemon(true);
                t.start();
            });
        } else {
            commentsList.getItems().setAll("Local recipe (no server comments).");
            postCommentBtn.setDisable(true);
        }

        HBox commentRow = new HBox(8, commentField, postCommentBtn);
        Button closeBtn = new Button("Close");
        closeBtn.setOnAction(ev -> modal.close());

        VBox layout = new VBox(10,
                header, meta,
                new Label("EPISODE TIMINGS"), episodesList,
                new Label("COMMUNITY COMMENTS"), commentsList, commentRow,
                closeBtn
        );
        layout.setPadding(new Insets(16));
        layout.setPrefWidth(540);

        Scene scene = new Scene(layout);
        scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());
        modal.setScene(scene);
        modal.showAndWait();
    }

    @FXML
    private void handleRate() {
        if (selectedRecipe == null || selectedRecipe.getId() == null) {
            statusLabel.setText("\u26A0 Cannot rate: recipe has no server ID.");
            return;
        }

        ChoiceDialog<Integer> dialog = new ChoiceDialog<>(5, 1, 2, 3, 4, 5);
        dialog.setTitle("Rate Recipe");
        dialog.setHeaderText("Rate \"" + selectedRecipe.getSeries() + "\"");
        dialog.setContentText("Your rating (1 = poor, 5 = excellent):");
        dialog.getDialogPane().getStylesheets().add(
                Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());

        dialog.showAndWait().ifPresent(score -> {
            long id = selectedRecipe.getId();
            new Thread(() -> {
                try {
                    apiClient.rateRecipe(id, score);
                    Platform.runLater(() -> statusLabel.setText("\u2713 Rated " + score + " stars \u2014 thank you!"));
                } catch (Exception ex) {
                    logger.error("TrimDB rate failed", ex);
                    Platform.runLater(() -> statusLabel.setText(formatFriendlyError("Rating failed", ex)));
                }
            }, "trimdb-rate").start();
        });
    }

    @FXML
    private void handleReport() {
        if (selectedRecipe == null || selectedRecipe.getId() == null) {
            statusLabel.setText("\u26A0 Cannot report: recipe has no server ID.");
            return;
        }

        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Report \"" + selectedRecipe.getSeries() + "\" as having incorrect timings?",
                ButtonType.YES, ButtonType.NO);
        confirm.setTitle("Report Recipe");
        confirm.setHeaderText(null);
        confirm.getDialogPane().getStylesheets().add(
                Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());

        confirm.showAndWait().filter(btn -> btn == ButtonType.YES).ifPresent(btn -> {
            long id = selectedRecipe.getId();
            new Thread(() -> {
                try {
                    apiClient.reportRecipe(id);
                    Platform.runLater(() -> statusLabel.setText("\u2713 Recipe reported. Thank you for the feedback!"));
                } catch (Exception ex) {
                    logger.error("TrimDB report failed", ex);
                    Platform.runLater(() -> statusLabel.setText(formatFriendlyError("Report failed", ex)));
                }
            }, "trimdb-report").start();
        });
    }

    public TrimRecipe getSelectedRecipe() {
        return selectedRecipe;
    }

    @FXML
    private void handleApply() {
        if (selectedRecipe != null) {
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

    public static String formatFriendlyError(String prefix, Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof java.net.ConnectException) {
                return "\u26A0 Cannot connect to TrimDB server ("
                        + io.github.taylan1477.massvideocutter.util.AppSettings.getInstance().getTrimDbBaseUrl()
                        + "). Is it running?";
            }
            cursor = cursor.getCause();
        }
        cursor = ex;
        while (cursor != null) {
            if (cursor.getMessage() != null && !cursor.getMessage().isBlank()) {
                return "\u26A0 " + prefix + ": " + cursor.getMessage();
            }
            cursor = cursor.getCause();
        }
        return "\u26A0 " + prefix + ": Server unreachable or unknown network error.";
    }

    private static final DateTimeFormatter CREATED_DISPLAY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    public static String formatCreatedDate(String rawCreated) {
        if (rawCreated == null || rawCreated.isBlank()) {
            return "";
        }
        String trimmed = rawCreated.trim();
        try {
            return LocalDateTime.parse(trimmed).format(CREATED_DISPLAY_FORMAT);
        } catch (Exception ignored) {
        }
        try {
            return Instant.parse(trimmed).atZone(ZoneId.systemDefault()).format(CREATED_DISPLAY_FORMAT);
        } catch (Exception ignored) {
        }
        return trimmed.length() >= 16 ? trimmed.substring(0, 16).replace('T', ' ') : trimmed;
    }
}
