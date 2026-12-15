package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.trimdb.RankProgressHelper;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;

import java.util.Optional;

/**
 * Modal controller for editing the signed-in user's TrimDB profile ({@code PUT /api/users/me}).
 */
public class EditProfileController {

    @FXML private ProgressIndicator savingIndicator;
    @FXML private Label avatarInitialsLabel;
    @FXML private ImageView avatarPreviewView;
    @FXML private TextField avatarUrlField;
    @FXML private Button btnPreviewAvatar;
    @FXML private TextField displayNameField;
    @FXML private TextField customTitleField;
    @FXML private Label bioCounterLabel;
    @FXML private TextArea bioArea;
    @FXML private Label errorLabel;
    @FXML private Button btnCancel;
    @FXML private Button btnSave;

    private boolean saved = false;

    @FXML
    public void initialize() {
        avatarPreviewView.setClip(new Circle(32, 32, 32));
        bioArea.textProperty().addListener((obs, oldVal, newVal) -> {
            int len = newVal != null ? newVal.length() : 0;
            bioCounterLabel.setText(len + " / 500");
        });
        displayNameField.textProperty().addListener((obs, oldVal, newVal) ->
                avatarInitialsLabel.setText(RankProgressHelper.computeInitials(newVal)));
    }

    public void initProfile(TrimDbApiClient.PublicProfile profile) {
        if (profile == null) {
            return;
        }
        String name = profile.displayName() != null ? profile.displayName() : "";
        displayNameField.setText(name);
        customTitleField.setText(profile.customTitle() != null ? profile.customTitle() : "");
        avatarUrlField.setText(profile.avatarUrl() != null ? profile.avatarUrl() : "");
        bioArea.setText(profile.bio() != null ? profile.bio() : "");
        avatarInitialsLabel.setText(RankProgressHelper.computeInitials(name));
        errorLabel.setText("");
        loadAvatarPreview(avatarUrlField.getText());
    }

    public boolean isSaved() {
        return saved;
    }

    @FXML
    private void handlePreviewAvatar() {
        String url = avatarUrlField.getText() != null ? avatarUrlField.getText().trim() : "";
        if (!url.isEmpty() && !url.startsWith("https://")) {
            errorLabel.setText("Avatar URL must start with https://");
            avatarPreviewView.setVisible(false);
            avatarPreviewView.setImage(null);
            return;
        }
        errorLabel.setText("");
        loadAvatarPreview(url);
    }

    @FXML
    private void handleSave() {
        String displayName = displayNameField.getText() != null ? displayNameField.getText().trim() : "";
        String customTitle = customTitleField.getText() != null ? customTitleField.getText().trim() : "";
        String avatarUrl = avatarUrlField.getText() != null ? avatarUrlField.getText().trim() : "";
        String bio = bioArea.getText() != null ? bioArea.getText().trim() : "";

        Optional<String> validationError = RankProgressHelper.validateProfileEdit(
                displayName, bio, avatarUrl, customTitle);
        if (validationError.isPresent()) {
            errorLabel.setText(validationError.get());
            return;
        }

        setSaving(true);
        errorLabel.setText("");

        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimDbApiClient.UserProfile updated = client.updateMyProfile(
                        displayName, bio, avatarUrl, customTitle);
                if (updated != null && updated.displayName() != null && !updated.displayName().isBlank()) {
                    AppSettings settings = AppSettings.getInstance();
                    settings.setUserDisplayName(updated.displayName());
                    settings.save();
                }
                Platform.runLater(() -> {
                    setSaving(false);
                    saved = true;
                    closeDialog();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    setSaving(false);
                    errorLabel.setText(ex.getMessage() != null ? ex.getMessage() : "Profile update failed.");
                });
            }
        }, "trimdb-edit-profile");
        worker.setDaemon(true);
        worker.start();
    }

    @FXML
    private void handleCancel() {
        closeDialog();
    }

    private void loadAvatarPreview(String rawUrl) {
        String url = rawUrl != null ? rawUrl.trim() : "";
        if (url.isEmpty() || !url.startsWith("https://")) {
            avatarPreviewView.setVisible(false);
            avatarPreviewView.setImage(null);
            return;
        }
        Image image = new Image(url, 64, 64, true, true, true);
        image.errorProperty().addListener((obs, wasErr, isErr) -> {
            if (isErr) {
                avatarPreviewView.setVisible(false);
                avatarPreviewView.setImage(null);
            }
        });
        image.progressProperty().addListener((obs, oldP, newP) -> {
            if (newP.doubleValue() >= 1.0 && !image.isError()) {
                avatarPreviewView.setImage(image);
                avatarPreviewView.setVisible(true);
            }
        });
    }

    private void setSaving(boolean busy) {
        savingIndicator.setVisible(busy);
        btnSave.setDisable(busy);
        btnCancel.setDisable(busy);
        btnPreviewAvatar.setDisable(busy);
    }

    private void closeDialog() {
        Stage stage = (Stage) btnCancel.getScene().getWindow();
        stage.close();
    }
}
