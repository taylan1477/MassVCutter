package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.metadata.AnimeMetadataClient;
import io.github.taylan1477.massvideocutter.core.metadata.SeriesMetadata;
import io.github.taylan1477.massvideocutter.core.trimdb.EpisodeMatcher;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ExportDialogController {

    @FXML private TextField seriesNameField;
    @FXML private TextField descriptionField;
    @FXML private TextField contributorField;
    @FXML private Label statsLabel;
    @FXML private Label metadataStatusLabel;
    @FXML private Button autoFillMetadataButton;
    @FXML private CheckBox exportJsonCheckBox;

    private boolean confirmed = false;
    private boolean exportJsonRequested = false;
    private int episodeCount = 0;
    private TrimRecipe generatedRecipe;

    public void initData(Map<File, VolumeAnalyzer.IntroOutroResult> detectionResults) {
        generatedRecipe = new TrimRecipe();
        List<EpisodeTrim> episodes = new ArrayList<>();

        for (Map.Entry<File, VolumeAnalyzer.IntroOutroResult> entry : detectionResults.entrySet()) {
            File file = entry.getKey();
            VolumeAnalyzer.IntroOutroResult result = entry.getValue();

            Double duration = result.videoDuration;
            if (duration == null || duration <= 0) {
                try {
                    duration = VolumeAnalyzer.getVideoDuration(file.getAbsolutePath());
                } catch (Exception e) {
                    continue;
                }
            }
            if (duration <= 0) continue;

            int epNum = EpisodeMatcher.extractEpisodeNumber(file.getName(), null);
            if (epNum == -1) epNum = episodes.size() + 1;

            EpisodeTrim ep = new EpisodeTrim(epNum, duration);
            if (result.introStart != -1 && result.introEnd != -1) {
                ep.setIntroStart(result.introStart);
                ep.setIntroEnd(result.introEnd);
            }
            if (result.outroStart != -1 && result.outroEnd != -1) {
                ep.setOutroStart(result.outroStart);
                ep.setOutroEnd(result.outroEnd);
            }
            episodes.add(ep);
        }

        generatedRecipe.setEpisodes(episodes);
        episodeCount = episodes.size();
        updateStatsLabel();

        String savedName = AppSettings.getInstance().getUserDisplayName();
        if (savedName != null && !savedName.isBlank() && contributorField != null) {
            contributorField.setText(savedName);
        }
    }

    @FXML
    private void handleExportJsonToggle() {
        updateStatsLabel();
    }

    private void updateStatsLabel() {
        if (statsLabel == null) {
            return;
        }
        boolean alsoJson = exportJsonCheckBox != null && exportJsonCheckBox.isSelected();
        String destination = alsoJson ? "TrimDB (Online) + Local JSON" : "TrimDB (Online)";
        statsLabel.setText("Episodes ready: " + episodeCount + "\nDestination: " + destination);
    }

    @FXML
    private void handleAutoFillMetadata() {
        String query = seriesNameField.getText() != null ? seriesNameField.getText().trim() : "";
        if (query.isEmpty()) {
            if (metadataStatusLabel != null) {
                metadataStatusLabel.setText("Enter a series name first.");
            }
            return;
        }
        if (autoFillMetadataButton != null) autoFillMetadataButton.setDisable(true);
        if (metadataStatusLabel != null) metadataStatusLabel.setText("Searching AniList / MAL...");

        Thread worker = new Thread(() -> {
            try {
                AnimeMetadataClient client = new AnimeMetadataClient();
                List<SeriesMetadata> matches = client.searchBest(query, 8);
                Platform.runLater(() -> {
                    if (autoFillMetadataButton != null) autoFillMetadataButton.setDisable(false);
                    if (matches.isEmpty()) {
                        if (metadataStatusLabel != null) metadataStatusLabel.setText("No matching anime found.");
                        return;
                    }
                    if (matches.size() == 1) {
                        applySelectedMetadata(matches.get(0));
                        return;
                    }

                    Map<String, SeriesMetadata> options = new LinkedHashMap<>();
                    for (SeriesMetadata match : matches) {
                        options.putIfAbsent(match.pickerLabel(), match);
                    }
                    List<String> labels = List.copyOf(options.keySet());
                    if (labels.size() == 1) {
                        applySelectedMetadata(options.get(labels.get(0)));
                        return;
                    }

                    ChoiceDialog<String> picker = new ChoiceDialog<>(labels.get(0), labels);
                    picker.setTitle("Select Anime Version");
                    picker.setHeaderText("Multiple versions matched '" + query + "'. Choose the exact series:");
                    picker.setContentText("Version:");
                    if (seriesNameField.getScene() != null) {
                        picker.initOwner(seriesNameField.getScene().getWindow());
                    }
                    picker.showAndWait().ifPresent(chosenLabel -> {
                        SeriesMetadata chosen = options.get(chosenLabel);
                        if (chosen != null) {
                            applySelectedMetadata(chosen);
                        }
                    });
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    if (autoFillMetadataButton != null) autoFillMetadataButton.setDisable(false);
                    if (metadataStatusLabel != null) metadataStatusLabel.setText("Metadata lookup failed.");
                });
            }
        }, "anime-metadata-lookup");
        worker.setDaemon(true);
        worker.start();
    }

    private void applySelectedMetadata(SeriesMetadata chosen) {
        String versionedTitle = chosen.titledWithVersion();
        if (!versionedTitle.isBlank()) {
            seriesNameField.setText(versionedTitle);
        }
        String epInfo = chosen.episodes() != null ? chosen.episodes() + " eps" : "";
        String desc = chosen.description() != null ? chosen.description().replaceAll("<[^>]+>", "").trim() : "";
        if (desc.length() > 140) desc = desc.substring(0, 137) + "...";
        descriptionField.setText((epInfo.isEmpty() ? "" : epInfo + " - ") + desc);

        if (metadataStatusLabel != null) {
            metadataStatusLabel.setText("Filled from " + chosen.source().toUpperCase(Locale.ROOT) + ": " + versionedTitle);
        }
    }

    @FXML
    private void handleExport() {
        if (seriesNameField.getText().trim().isEmpty()) {
            seriesNameField.setStyle("-fx-border-color: red;");
            return;
        }

        generatedRecipe.setSeries(seriesNameField.getText().trim());
        generatedRecipe.setDescription(descriptionField.getText().trim());
        generatedRecipe.setContributor(contributorField.getText().trim().isEmpty() ? "Anonymous" : contributorField.getText().trim());

        confirmed = true;
        exportJsonRequested = exportJsonCheckBox != null && exportJsonCheckBox.isSelected();
        closeDialog();
    }

    @FXML
    private void handleCancel() {
        confirmed = false;
        closeDialog();
    }

    private void closeDialog() {
        Stage stage = (Stage) seriesNameField.getScene().getWindow();
        stage.close();
    }

    public boolean isConfirmed() { return confirmed; }
    public TrimRecipe getRecipe() { return generatedRecipe; }
    public boolean isExportJsonRequested() { return exportJsonRequested; }
}
