package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.util.AppVersion;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.net.URI;
import java.util.Objects;

/**
 * Opens modal utility dialogs (Settings, About, Account Login).
 */
public class DialogHelper {

    private static final Logger logger = LoggerFactory.getLogger(DialogHelper.class);
    private static final String STYLE_CSS = "/io/github/taylan1477/massvideocutter/css/style.css";

    public void openSettings(Window owner) {
        try {
            FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(
                    getClass().getResource("/io/github/taylan1477/massvideocutter/settings.fxml")));
            Parent root = loader.load();

            Stage settingsStage = new Stage();
            settingsStage.setTitle("Settings \u2014 MassVCutter");
            settingsStage.initModality(Modality.APPLICATION_MODAL);
            settingsStage.initOwner(owner);

            Scene scene = new Scene(root);
            scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());

            settingsStage.setScene(scene);
            settingsStage.setResizable(false);
            settingsStage.showAndWait();
        } catch (Exception e) {
            logger.error("Failed to open Settings dialog", e);
        }
    }

    public void openLoginDialog(Window owner) {
        try {
            FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(
                    getClass().getResource("/io/github/taylan1477/massvideocutter/login_dialog.fxml")));
            Parent root = loader.load();

            Stage loginStage = new Stage();
            loginStage.setTitle("TrimDB Account");
            loginStage.initModality(Modality.APPLICATION_MODAL);
            loginStage.initOwner(owner);

            Scene scene = new Scene(root);
            scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());

            loginStage.setScene(scene);
            loginStage.setResizable(false);
            loginStage.showAndWait();
        } catch (Exception e) {
            logger.error("Failed to open TrimDB Account dialog", e);
        }
    }

    public void showAboutDialog() {
        Alert about = new Alert(Alert.AlertType.NONE);
        about.setTitle("About " + AppVersion.APP_NAME);
        about.setHeaderText(AppVersion.DISPLAY_TITLE);

        VBox content = new VBox(8);
        content.setPadding(new Insets(10));

        Label titleLabel = new Label(AppVersion.APP_NAME);
        titleLabel.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #FFA500;");

        Label versionLabel = new Label("Version " + AppVersion.CURRENT);
        versionLabel.setStyle("-fx-font-size: 13px; -fx-text-fill: #cccccc;");

        Label descLabel = new Label("Mass Video Cutter \u2014 Batch trim tool with\naudio-based intro/outro detection for anime.");
        descLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: #aaaaaa;");
        descLabel.setWrapText(true);

        Label devLabel = new Label("Developer: Taylan \u00D6zg\u00FCr \u00D6zdemir");
        devLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: #cccccc;");

        Hyperlink githubLink = new Hyperlink("github.com/taylan1477/MassVCutter");
        githubLink.setStyle("-fx-font-size: 12px; -fx-text-fill: #00BFFF;");
        githubLink.setOnAction(e -> {
            try {
                Desktop.getDesktop().browse(new URI("https://github.com/taylan1477/MassVCutter"));
            } catch (Exception ex) {
                logger.error("Failed to open GitHub link", ex);
            }
        });

        Label licenseLabel = new Label("License: MIT");
        licenseLabel.setStyle("-fx-font-size: 11px; -fx-text-fill: #888888;");

        Label techLabel = new Label("Built with Java 23 \u2022 JavaFX 23 \u2022 FFmpeg");
        techLabel.setStyle("-fx-font-size: 11px; -fx-text-fill: #888888;");

        content.getChildren().addAll(
                titleLabel, versionLabel, descLabel,
                new Separator(),
                devLabel, githubLink,
                new Separator(),
                licenseLabel, techLabel
        );

        about.getDialogPane().setContent(content);
        about.getDialogPane().setPrefWidth(360);
        about.getButtonTypes().add(ButtonType.CLOSE);

        about.getDialogPane().setStyle(
                "-fx-background-color: #2b2b2b;" +
                "-fx-border-color: #FFA500; -fx-border-width: 1px;"
        );
        about.getDialogPane().lookup(".header-panel").setStyle("-fx-background-color: #1a1a1a;");

        about.showAndWait();
    }
}
