package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.trimdb.DesktopOAuthHelper;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Controller for the TrimDB Account / Sign-In dialog.
 */
public class LoginDialogController {

    private static final Logger logger = LoggerFactory.getLogger(LoginDialogController.class);

    @FXML private ProgressIndicator loadingIndicator;
    @FXML private VBox signedInBox;
    @FXML private Label signedInNameLabel;
    @FXML private Label signedInEmailLabel;
    @FXML private Label personalStatsLabel;
    @FXML private Button signOutButton;
    @FXML private VBox signedOutBox;
    @FXML private Button googleLoginButton;
    @FXML private VBox devLoginBox;
    @FXML private TextField emailField;
    @FXML private TextField displayNameField;
    @FXML private Button devLoginButton;
    @FXML private Label statusLabel;

    private final AppSettings settings = AppSettings.getInstance();
    private final DesktopOAuthHelper oauthHelper = new DesktopOAuthHelper();

    @FXML
    public void initialize() {
        refreshAuthStateView();
        loadServerAuthConfigAsync();
    }

    private void refreshAuthStateView() {
        boolean loggedIn = settings.isLoggedIn();
        signedInBox.setVisible(loggedIn);
        signedInBox.setManaged(loggedIn);
        signedOutBox.setVisible(!loggedIn);
        signedOutBox.setManaged(!loggedIn);

        if (loggedIn) {
            String name = settings.getUserDisplayName().isBlank() ? "Signed-in User" : settings.getUserDisplayName();
            signedInNameLabel.setText("Signed in as: " + name);
            signedInEmailLabel.setText(settings.getUserEmail());
            loadMyTelemetryAsync();
        }
    }

    private void loadServerAuthConfigAsync() {
        setBusy(true, "Checking TrimDB server...");
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimDbApiClient.AuthConfig config = client.getAuthConfig();
                Platform.runLater(() -> {
                    setBusy(false, "");
                    googleLoginButton.setDisable(!config.googleOAuthConfigured());
                    if (!config.googleOAuthConfigured()) {
                        googleLoginButton.setText("Sign in with Google (Not configured on server)");
                    }
                    devLoginBox.setVisible(config.devLoginEnabled());
                    devLoginBox.setManaged(config.devLoginEnabled());
                });
            } catch (Exception ex) {
                logger.debug("Could not reach TrimDB server for auth config: {}", ex.getMessage());
                Platform.runLater(() -> {
                    setBusy(false, "TrimDB server offline (" + settings.getTrimDbBaseUrl() + ").");
                    googleLoginButton.setDisable(true);
                });
            }
        }, "trimdb-auth-config");
        worker.setDaemon(true);
        worker.start();
    }

    private void loadMyTelemetryAsync() {
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimDbApiClient.TelemetrySummary stats = client.getMyTelemetrySummary();
                Platform.runLater(() -> {
                    if (stats != null) {
                        personalStatsLabel.setText(String.format(
                                "Videos trimmed: %d  |  Time saved: %.1f min",
                                stats.totalVideosTrimmed(),
                                stats.totalSecondsSaved() / 60.0
                        ));
                    } else {
                        personalStatsLabel.setText("Stats unavailable (token may be expired).");
                    }
                });
            } catch (Exception ex) {
                Platform.runLater(() -> personalStatsLabel.setText("Could not load personal telemetry (server offline)."));
            }
        }, "trimdb-my-telemetry");
        worker.setDaemon(true);
        worker.start();
    }

    @FXML
    private void handleGoogleLogin() {
        setBusy(true, "Waiting for Google sign-in in your browser...");
        Thread worker = new Thread(() -> {
            try {
                DesktopOAuthHelper.CallbackResult res = oauthHelper.authenticateWithBrowser(
                        settings.getTrimDbBaseUrl(), 120);
                settings.setAuthToken(res.token());
                settings.setUserDisplayName(res.displayName());
                settings.setUserEmail(res.email());
                settings.save();
                Platform.runLater(() -> {
                    setBusy(false, "Signed in with Google!");
                    refreshAuthStateView();
                });
            } catch (Exception ex) {
                logger.error("Google OAuth sign-in failed", ex);
                Platform.runLater(() -> setBusy(false, "Google sign-in failed: " + ex.getMessage()));
            }
        }, "trimdb-google-oauth");
        worker.setDaemon(true);
        worker.start();
    }

    @FXML
    private void handleDevLogin() {
        String email = emailField.getText() != null ? emailField.getText().trim() : "";
        String displayName = displayNameField.getText() != null ? displayNameField.getText().trim() : "";
        if (email.isEmpty() || displayName.isEmpty()) {
            statusLabel.setText("Please enter both email and display name.");
            return;
        }

        setBusy(true, "Signing in...");
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimDbApiClient.AuthSession session = client.devLogin(email, displayName);
                settings.setAuthToken(session.token());
                settings.setUserDisplayName(session.user() != null ? session.user().displayName() : displayName);
                settings.setUserEmail(session.user() != null ? session.user().email() : email);
                settings.save();
                Platform.runLater(() -> {
                    setBusy(false, "Signed in successfully!");
                    refreshAuthStateView();
                });
            } catch (Exception ex) {
                logger.error("Dev login failed", ex);
                Platform.runLater(() -> setBusy(false, "Dev login failed: " + ex.getMessage()));
            }
        }, "trimdb-dev-login");
        worker.setDaemon(true);
        worker.start();
    }

    @FXML
    private void handleSignOut() {
        settings.clearAuth();
        settings.save();
        statusLabel.setText("Signed out.");
        refreshAuthStateView();
    }

    @FXML
    private void handleClose() {
        Stage stage = (Stage) statusLabel.getScene().getWindow();
        stage.close();
    }

    private void setBusy(boolean busy, String message) {
        loadingIndicator.setVisible(busy);
        googleLoginButton.setDisable(busy);
        devLoginButton.setDisable(busy);
        signOutButton.setDisable(busy);
        statusLabel.setText(message != null ? message : "");
    }
}
