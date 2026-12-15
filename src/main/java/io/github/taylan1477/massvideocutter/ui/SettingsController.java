package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.util.AppSettings;
import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextField;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;

import java.io.File;

/**
 * Controller for the Settings dialog.
 */
public class SettingsController {

    @FXML private TextField outputDirField;
    @FXML private TextField trimDbUrlField;
    @FXML private TextField malClientIdField;
    @FXML private ComboBox<String> languageComboBox;

    private final AppSettings settings = AppSettings.getInstance();

    @FXML
    public void initialize() {
        outputDirField.setText(settings.getOutputDirectory());
        if (trimDbUrlField != null) {
            trimDbUrlField.setText(settings.getTrimDbBaseUrl());
        }
        if (malClientIdField != null) {
            malClientIdField.setText(settings.getMalClientId());
        }
        if (languageComboBox != null) {
            languageComboBox.getItems().setAll("English (EN)", "T\u00fcrk\u00e7e (TR)");
            languageComboBox.getSelectionModel().select("tr".equalsIgnoreCase(settings.getLanguage()) ? 1 : 0);
        }
    }

    @FXML
    private void handleBrowseOutput() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Select Output Directory");

        String current = outputDirField.getText();
        if (current != null && !current.isEmpty()) {
            File dir = new File(current);
            if (dir.exists()) {
                chooser.setInitialDirectory(dir);
            }
        }

        File selected = chooser.showDialog(outputDirField.getScene().getWindow());
        if (selected != null) {
            outputDirField.setText(selected.getAbsolutePath());
        }
    }

    @FXML
    private void handleClearOutput() {
        outputDirField.setText("");
    }

    @FXML
    private void handleSave() {
        settings.setOutputDirectory(outputDirField.getText().trim());
        if (trimDbUrlField != null) {
            String previousUrl = settings.getTrimDbBaseUrl();
            settings.setTrimDbBaseUrl(trimDbUrlField.getText().trim());
            if (!previousUrl.equalsIgnoreCase(settings.getTrimDbBaseUrl())) {
                // Prevent leaking a JWT issued by the previous server to a newly configured origin
                settings.clearAuth();
            }
        }
        if (malClientIdField != null) {
            settings.setMalClientId(malClientIdField.getText().trim());
        }
        if (languageComboBox != null) {
            String sel = languageComboBox.getSelectionModel().getSelectedItem();
            settings.setLanguage(sel != null && sel.contains("TR") ? "tr" : "en");
        }
        settings.save();
        closeDialog();
    }

    @FXML
    private void handleCancel() {
        closeDialog();
    }

    private void closeDialog() {
        Stage stage = (Stage) outputDirField.getScene().getWindow();
        stage.close();
    }
}
