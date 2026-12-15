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
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Optional;

/**
 * Modal controller for editing the signed-in user's TrimDB profile ({@code PUT /api/users/me}
 * and local image upload via {@code POST /api/users/me/avatar}).
 */
public class EditProfileController {

    private static final int AVATAR_EXPORT_SIZE = 128;
    private static final long MAX_LOCAL_IMAGE_BYTES = 10L * 1024L * 1024L;

    @FXML private ProgressIndicator savingIndicator;
    @FXML private Label avatarInitialsLabel;
    @FXML private ImageView avatarPreviewView;
    @FXML private Button btnChooseAvatar;
    @FXML private Button btnRemoveAvatar;
    @FXML private Label avatarStatusLabel;
    @FXML private TextField displayNameField;
    @FXML private TextField customTitleField;
    @FXML private Label bioCounterLabel;
    @FXML private TextArea bioArea;
    @FXML private Label errorLabel;
    @FXML private Button btnCancel;
    @FXML private Button btnSave;

    private boolean saved = false;
    private String currentAvatarUrl = "";
    private byte[] pendingAvatarPng = null;
    private boolean removeAvatarRequested = false;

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
        currentAvatarUrl = profile.avatarUrl() != null ? profile.avatarUrl() : "";
        pendingAvatarPng = null;
        removeAvatarRequested = false;
        bioArea.setText(profile.bio() != null ? profile.bio() : "");
        avatarInitialsLabel.setText(RankProgressHelper.computeInitials(name));
        errorLabel.setText("");
        avatarStatusLabel.setText(currentAvatarUrl.isBlank()
                ? "PNG or JPG (cropped to 128x128)"
                : "Current avatar loaded");
        loadAvatarPreviewAsync(currentAvatarUrl);
    }

    public boolean isSaved() {
        return saved;
    }

    @FXML
    private void handleChooseAvatar() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select Profile Avatar");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Image Files (*.png, *.jpg, *.jpeg)", "*.png", "*.jpg", "*.jpeg")
        );
        File file = chooser.showOpenDialog(btnChooseAvatar.getScene().getWindow());
        if (file == null) {
            return;
        }
        try {
            if (!Files.isRegularFile(file.toPath()) || Files.size(file.toPath()) > MAX_LOCAL_IMAGE_BYTES) {
                errorLabel.setText("Image file must be <= 10 MB.");
                return;
            }
            byte[] scaledPng = loadAndScaleAvatar(file);
            pendingAvatarPng = scaledPng;
            removeAvatarRequested = false;
            avatarPreviewView.setImage(new Image(new ByteArrayInputStream(scaledPng)));
            avatarPreviewView.setVisible(true);
            avatarStatusLabel.setText("Selected: " + file.getName() + " (" + (scaledPng.length / 1024) + " KB)");
            errorLabel.setText("");
        } catch (Exception ex) {
            errorLabel.setText("Could not load selected image: " + ex.getMessage());
        }
    }

    @FXML
    private void handleRemoveAvatar() {
        pendingAvatarPng = null;
        removeAvatarRequested = true;
        currentAvatarUrl = "";
        avatarPreviewView.setVisible(false);
        avatarPreviewView.setImage(null);
        avatarStatusLabel.setText("Avatar will be cleared on Save");
        errorLabel.setText("");
    }

    @FXML
    private void handleSave() {
        String displayName = displayNameField.getText() != null ? displayNameField.getText().trim() : "";
        String customTitle = customTitleField.getText() != null ? customTitleField.getText().trim() : "";
        String bio = bioArea.getText() != null ? bioArea.getText().trim() : "";
        String preservedUrl = removeAvatarRequested ? "" : currentAvatarUrl;

        Optional<String> validationError = RankProgressHelper.validateProfileEdit(
                displayName, bio, preservedUrl, customTitle);
        if (validationError.isPresent()) {
            errorLabel.setText(validationError.get());
            return;
        }

        final byte[] uploadBytes = pendingAvatarPng;
        final boolean deleteAvatar = removeAvatarRequested;
        setSaving(true);
        errorLabel.setText("");

        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                String effectiveAvatarUrl = preservedUrl;
                if (deleteAvatar) {
                    client.deleteMyAvatar();
                    effectiveAvatarUrl = "";
                } else if (uploadBytes != null) {
                    TrimDbApiClient.UserProfile avatarUpdated = client.uploadMyAvatar(uploadBytes);
                    if (avatarUpdated != null && avatarUpdated.avatarUrl() != null) {
                        effectiveAvatarUrl = avatarUpdated.avatarUrl();
                    }
                }

                TrimDbApiClient.UserProfile updated = client.updateMyProfile(
                        displayName, bio, effectiveAvatarUrl, customTitle);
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

    private void loadAvatarPreviewAsync(String avatarUrl) {
        if (avatarUrl == null || avatarUrl.isBlank()) {
            avatarPreviewView.setVisible(false);
            avatarPreviewView.setImage(null);
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                byte[] bytes = new TrimDbApiClient().fetchSafeAvatarBytes(avatarUrl);
                Platform.runLater(() -> {
                    if (pendingAvatarPng != null || removeAvatarRequested) {
                        return;
                    }
                    if (bytes != null && bytes.length > 0) {
                        Image image = new Image(new ByteArrayInputStream(bytes));
                        if (!image.isError()) {
                            avatarPreviewView.setImage(image);
                            avatarPreviewView.setVisible(true);
                            return;
                        }
                    }
                    avatarPreviewView.setVisible(false);
                    avatarPreviewView.setImage(null);
                });
            } catch (Exception ignored) {
                Platform.runLater(() -> {
                    if (pendingAvatarPng == null) {
                        avatarPreviewView.setVisible(false);
                        avatarPreviewView.setImage(null);
                    }
                });
            }
        }, "edit-profile-avatar-load");
        worker.setDaemon(true);
        worker.start();
    }

    private static byte[] loadAndScaleAvatar(File imageFile) throws IOException {
        BufferedImage src = ImageIO.read(imageFile);
        if (src == null || src.getWidth() <= 0 || src.getHeight() <= 0) {
            throw new IOException("Unsupported or unreadable image file");
        }
        int size = Math.min(src.getWidth(), src.getHeight());
        int x = (src.getWidth() - size) / 2;
        int y = (src.getHeight() - size) / 2;

        BufferedImage dst = new BufferedImage(AVATAR_EXPORT_SIZE, AVATAR_EXPORT_SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, AVATAR_EXPORT_SIZE, AVATAR_EXPORT_SIZE, x, y, x + size, y + size, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if (!ImageIO.write(dst, "png", baos)) {
            throw new IOException("PNG encoding failed");
        }
        return baos.toByteArray();
    }

    private void setSaving(boolean busy) {
        savingIndicator.setVisible(busy);
        btnSave.setDisable(busy);
        btnCancel.setDisable(busy);
        btnChooseAvatar.setDisable(busy);
        btnRemoveAvatar.setDisable(busy);
    }

    private void closeDialog() {
        Stage stage = (Stage) btnCancel.getScene().getWindow();
        stage.close();
    }
}
