package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Generates a temporary stream-copied preview clip for [start, end] and displays it in a modal player.
 */
public class VideoPreview {

    private static final Logger logger = LoggerFactory.getLogger(VideoPreview.class);
    private static final String STYLE_CSS = "/io/github/taylan1477/massvideocutter/css/style.css";

    public void showPreviewModal(Window owner, File sourceFile, double startSec, double endSec) {
        if (sourceFile == null || !sourceFile.exists() || endSec <= startSec) {
            return;
        }

        Stage stage = new Stage();
        stage.setTitle("Output Preview \u2014 " + sourceFile.getName());
        stage.initModality(Modality.APPLICATION_MODAL);
        if (owner != null) {
            stage.initOwner(owner);
        }

        Label statusLabel = new Label("Rendering fast stream-copy preview...");
        statusLabel.setStyle("-fx-text-fill: #cccccc;");

        MediaView mediaView = new MediaView();
        mediaView.setFitWidth(640);
        mediaView.setFitHeight(360);
        mediaView.setPreserveRatio(true);

        Button playPauseBtn = new Button("\u25B6 Play");
        playPauseBtn.setDisable(true);
        Button closeBtn = new Button("Close");

        HBox controls = new HBox(10, playPauseBtn, closeBtn);
        controls.setAlignment(Pos.CENTER);

        VBox root = new VBox(12, statusLabel, mediaView, controls);
        root.setPadding(new Insets(16));
        root.setAlignment(Pos.CENTER);
        root.setPrefWidth(680);

        Scene scene = new Scene(root);
        scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());
        stage.setScene(scene);

        final Path[] tempClip = new Path[1];
        final MediaPlayer[] playerRef = new MediaPlayer[1];

        Runnable cleanup = () -> {
            if (playerRef[0] != null) {
                playerRef[0].stop();
                playerRef[0].dispose();
                playerRef[0] = null;
            }
            if (tempClip[0] != null) {
                try {
                    Files.deleteIfExists(tempClip[0]);
                } catch (Exception ignored) {}
            }
        };

        closeBtn.setOnAction(e -> {
            cleanup.run();
            stage.close();
        });
        stage.setOnCloseRequest(e -> cleanup.run());

        Task<Path> renderTask = new Task<>() {
            @Override
            protected Path call() throws Exception {
                return createStreamCopyPreviewClip(sourceFile, startSec, endSec);
            }
        };

        renderTask.setOnSucceeded(e -> {
            Path clip = renderTask.getValue();
            tempClip[0] = clip;
            if (clip == null || !Files.exists(clip)) {
                statusLabel.setText("Could not generate preview clip.");
                return;
            }
            try {
                Media media = new Media(clip.toUri().toString());
                MediaPlayer mp = new MediaPlayer(media);
                playerRef[0] = mp;
                mediaView.setMediaPlayer(mp);
                playPauseBtn.setDisable(false);
                statusLabel.setText(String.format(Locale.US, "Preview: %.1fs -> %.1fs", startSec, endSec));

                playPauseBtn.setOnAction(ev -> {
                    if (mp.getStatus() == MediaPlayer.Status.PLAYING) {
                        mp.pause();
                        playPauseBtn.setText("\u25B6 Play");
                    } else {
                        mp.play();
                        playPauseBtn.setText("\u23F8 Pause");
                    }
                });
                mp.setOnError(() -> statusLabel.setText("JavaFX codec unsupported for live preview; clip saved temporarily."));
            } catch (Exception ex) {
                statusLabel.setText("Preview playback unavailable: " + ex.getMessage());
            }
        });

        renderTask.setOnFailed(e -> {
            logger.warn("Preview generation failed", renderTask.getException());
            Platform.runLater(() -> statusLabel.setText("Preview failed: " + renderTask.getException().getMessage()));
        });

        Thread worker = new Thread(renderTask, "output-preview-worker");
        worker.setDaemon(true);
        worker.start();

        stage.showAndWait();
    }

    public static Path createStreamCopyPreviewClip(File sourceFile, double startSec, double endSec) throws Exception {
        Path tempFile = Files.createTempFile("mvc_preview_", ".mp4");
        List<String> cmd = buildPreviewCommand(
                FFmpegWrapper.getExecutablePath(),
                sourceFile.getAbsolutePath(),
                tempFile.toAbsolutePath().toString(),
                startSec,
                endSec
        );

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        StringBuilder stderr = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                stderr.append(line).append('\n');
            }
        }
        boolean finished = process.waitFor(30, TimeUnit.SECONDS);
        if (!finished || process.exitValue() != 0) {
            process.destroyForcibly();
            Files.deleteIfExists(tempFile);
            throw new IllegalStateException("FFmpeg preview failed: " + stderr);
        }
        return tempFile;
    }

    public static List<String> buildPreviewCommand(String ffmpegPath, String inputPath, String outputPath,
                                                   double startSec, double endSec) {
        return List.of(
                ffmpegPath,
                "-y",
                "-ss", String.format(Locale.US, "%.3f", Math.max(0.0, startSec)),
                "-to", String.format(Locale.US, "%.3f", Math.max(startSec + 0.1, endSec)),
                "-accurate_seek",
                "-i", inputPath,
                "-c", "copy",
                "-avoid_negative_ts", "make_zero",
                outputPath
        );
    }
}
