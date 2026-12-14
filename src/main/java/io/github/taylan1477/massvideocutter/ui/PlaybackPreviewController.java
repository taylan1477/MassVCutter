package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.ffmpeg.VideoPreviewHelper;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.VideoItem;
import io.github.taylan1477.massvideocutter.util.VideoFormats;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Handles JavaFX MediaPlayer playback, hybrid FFmpeg remux/frame preview, and waveform caching.
 */
public class PlaybackPreviewController {

    private static final Logger logger = LoggerFactory.getLogger(PlaybackPreviewController.class);

    private final MediaView mediaView;
    private final ImageView framePreviewView;
    private final TimelineControl timelineControl;
    private final Label startTimeLabel;
    private final Label currentTimeLabel;
    private final Label endTimeLabel;
    private final Label infoLabel;
    private final Button btnPlayPause;
    private final TrimStateStore stateStore;
    private final Supplier<VideoItem> selectedVideoSupplier;
    private final Consumer<Boolean> restoringMarkersSetter;

    private final Map<String, double[]> waveformCache = new HashMap<>();
    private final ThumbnailGenerator thumbnailGenerator = new ThumbnailGenerator();
    private final AtomicLong frameRequestSeq = new AtomicLong(0);
    private final ExecutorService frameExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "frame-preview-worker");
        t.setDaemon(true);
        return t;
    });

    private MediaPlayer mediaPlayer;
    private volatile File framePreviewFile;

    public PlaybackPreviewController(
            MediaView mediaView,
            ImageView framePreviewView,
            TimelineControl timelineControl,
            Label startTimeLabel,
            Label currentTimeLabel,
            Label endTimeLabel,
            Label infoLabel,
            Button btnPlayPause,
            TrimStateStore stateStore,
            Supplier<VideoItem> selectedVideoSupplier,
            Consumer<Boolean> restoringMarkersSetter) {
        this.mediaView = mediaView;
        this.framePreviewView = framePreviewView;
        this.timelineControl = timelineControl;
        this.startTimeLabel = startTimeLabel;
        this.currentTimeLabel = currentTimeLabel;
        this.endTimeLabel = endTimeLabel;
        this.infoLabel = infoLabel;
        this.btnPlayPause = btnPlayPause;
        this.stateStore = stateStore;
        this.selectedVideoSupplier = selectedVideoSupplier;
        this.restoringMarkersSetter = restoringMarkersSetter;
    }

    public static String formatTime(double seconds) {
        int total = (int) seconds;
        int h = total / 3600;
        int m = (total % 3600) / 60;
        int s = total % 60;
        if (h > 0) {
            return String.format("%d:%02d:%02d", h, m, s);
        }
        return String.format("%02d:%02d", m, s);
    }

    public double getCurrentVideoDuration() {
        if (mediaPlayer != null) {
            Duration d = mediaPlayer.getTotalDuration();
            if (d != null && !d.isUnknown() && !d.isIndefinite()) {
                return d.toSeconds();
            }
        }
        return timelineControl != null ? timelineControl.getDuration() : 0;
    }

    public double getCurrentPlaybackTime() {
        if (mediaPlayer != null) {
            return mediaPlayer.getCurrentTime().toSeconds();
        }
        return framePreviewFile != null ? timelineControl.getCurrentTime() : -1;
    }

    public boolean isFramePreviewActive() {
        return framePreviewFile != null;
    }

    public void disposePlayer() {
        if (mediaPlayer != null) {
            mediaPlayer.stop();
            mediaPlayer.dispose();
            mediaPlayer = null;
        }
        if (mediaView != null) {
            mediaView.setMediaPlayer(null);
        }
    }

    public void playVideo(File file) {
        disposePlayer();
        timelineControl.resetZoom();
        timelineControl.setThumbnails(java.util.List.of());
        showLivePlayerMode();
        playWithMediaPlayer(file, file, false);
    }

    public void togglePlayPause() {
        if (mediaPlayer != null) {
            if (mediaPlayer.getStatus() == MediaPlayer.Status.PLAYING) {
                mediaPlayer.pause();
            } else {
                mediaPlayer.play();
            }
        }
    }

    public void seekFromTimeline(double time) {
        if (mediaPlayer != null) {
            mediaPlayer.seek(Duration.seconds(time));
            currentTimeLabel.setText(formatTime(time) + " / " + formatTime(timelineControl.getDuration()));
        } else if (framePreviewFile != null) {
            currentTimeLabel.setText(formatTime(time) + " / " + formatTime(timelineControl.getDuration()));
            requestFramePreview(framePreviewFile, time);
        }
    }

    public void seekRelative(double seconds) {
        if (mediaPlayer != null) {
            double currentSec = mediaPlayer.getCurrentTime().toSeconds();
            double targetSec = Math.max(0, Math.min(currentSec + seconds, mediaPlayer.getTotalDuration().toSeconds()));

            mediaPlayer.seek(Duration.seconds(targetSec));
            timelineControl.setCurrentTime(targetSec);

            logger.debug("Seek: {}s -> {}s", String.format("%.1f", currentSec), String.format("%.1f", targetSec));
        } else if (framePreviewFile != null) {
            double duration = timelineControl.getDuration();
            if (duration <= 0) return;
            double currentSec = timelineControl.getCurrentTime();
            double targetSec = Math.max(0, Math.min(currentSec + seconds, duration));

            timelineControl.setCurrentTime(targetSec);
            currentTimeLabel.setText(formatTime(targetSec) + " / " + formatTime(duration));
            requestFramePreview(framePreviewFile, targetSec);
        }
    }

    public void requestFramePreviewIfActive(double timeSeconds) {
        if (framePreviewFile != null) {
            requestFramePreview(framePreviewFile, timeSeconds);
        }
    }

    public void applyDetectionResult(VolumeAnalyzer.IntroOutroResult result) {
        restoringMarkersSetter.accept(true);
        try {
            timelineControl.setStartMarker(result.recommendedTrimStart);
            timelineControl.setEndMarker(result.recommendedTrimEnd);
            timelineControl.setSkipSegments(io.github.taylan1477.massvideocutter.core.SegmentCalculator.fromIntroOutro(result));
            startTimeLabel.setText("START: " + formatTime(result.recommendedTrimStart));
            endTimeLabel.setText("END: " + formatTime(result.recommendedTrimEnd));

            String info = String.format("Intro: 0-%ss | Outro: %s | Trim: %s-%s",
                    formatTime(result.introEnd),
                    result.outroStart > 0 ? formatTime(result.outroStart) + "s" : "N/A",
                    formatTime(result.recommendedTrimStart),
                    formatTime(result.recommendedTrimEnd));
            infoLabel.setText(info);
        } finally {
            restoringMarkersSetter.accept(false);
        }
    }

    public void shutdown() {
        disposePlayer();
        frameExecutor.shutdownNow();
    }

    private void showLivePlayerMode() {
        framePreviewFile = null;
        if (framePreviewView != null) {
            framePreviewView.setImage(null);
            framePreviewView.setVisible(false);
            framePreviewView.setManaged(false);
        }
        if (mediaView != null) {
            mediaView.setVisible(true);
            mediaView.setManaged(true);
        }
    }

    private void showFramePreviewMode(File file) {
        framePreviewFile = file;
        if (mediaView != null) {
            mediaView.setMediaPlayer(null);
            mediaView.setVisible(false);
            mediaView.setManaged(false);
        }
        if (framePreviewView != null) {
            framePreviewView.setVisible(true);
            framePreviewView.setManaged(true);
        }
    }

    private void playWithMediaPlayer(File originalFile, File mediaFile, boolean isRemuxedPreview) {
        try {
            Media media = new Media(mediaFile.toURI().toString());
            mediaPlayer = new MediaPlayer(media);
            showLivePlayerMode();
            mediaView.setMediaPlayer(mediaPlayer);
        } catch (Exception e) {
            if (!isRemuxedPreview) {
                logger.info("JavaFX preview not supported for {}, starting hybrid preview: {}", originalFile.getName(), e.getMessage());
                loadHybridPreview(originalFile);
            } else {
                logger.warn("Remuxed preview failed to load for {}, falling back to frame preview", originalFile.getName(), e);
                activateFramePreview(originalFile, getCurrentVideoDuration(), "remux-fallback");
            }
            return;
        }

        mediaPlayer.setVolume(1.0);

        mediaPlayer.setOnError(() -> {
            logger.info("JavaFX MediaPlayer error for {} (remuxed={})", originalFile.getName(), isRemuxedPreview);
            disposePlayer();
            if (!isRemuxedPreview) {
                loadHybridPreview(originalFile);
            } else {
                activateFramePreview(originalFile, getCurrentVideoDuration(), "remux-fallback");
            }
        });

        String readyMsg = isRemuxedPreview
                ? "Ready (Live Preview via fast remux - ." + VideoFormats.getExtension(originalFile.getName()) + ")"
                : "Ready";

        mediaPlayer.setOnReady(() -> {
            double duration = mediaPlayer.getMedia().getDuration().toSeconds();
            initializeTimelineAndWaveform(originalFile, duration, readyMsg);

            mediaPlayer.currentTimeProperty().addListener((obs, oldTime, newTime) -> {
                double current = newTime.toSeconds();
                timelineControl.setCurrentTime(current);
                currentTimeLabel.setText(formatTime(current) + " / " + formatTime(duration));
            });

            mediaPlayer.statusProperty().addListener((obs, oldStatus, newStatus) -> {
                if (btnPlayPause != null) {
                    btnPlayPause.setText(newStatus == MediaPlayer.Status.PLAYING ? "\u23F8" : "\u25B6");
                }
            });
        });

        mediaPlayer.pause();
    }

    private void loadHybridPreview(File file) {
        infoLabel.setText("Probing video format...");
        Task<VideoPreviewHelper.ProbeInfo> probeTask = new Task<>() {
            @Override
            protected VideoPreviewHelper.ProbeInfo call() {
                return VideoPreviewHelper.probe(file);
            }
        };

        probeTask.setOnSucceeded(e -> {
            if (!isStillSelected(file)) return;

            VideoPreviewHelper.ProbeInfo probe = probeTask.getValue();
            if (probe == null || probe.durationSeconds() <= 0) {
                infoLabel.setText("Error: Could not read video metadata for " + file.getName());
                return;
            }

            if (probe.isH264()) {
                infoLabel.setText("Preparing live preview (fast remux)...");
                Task<File> remuxTask = new Task<>() {
                    @Override
                    protected File call() {
                        return VideoPreviewHelper.remuxToPreviewMp4(file, probe.isJavaFxCompatibleAudio());
                    }
                };
                remuxTask.setOnSucceeded(ev -> {
                    if (!isStillSelected(file)) return;
                    File previewMp4 = remuxTask.getValue();
                    if (previewMp4 != null && previewMp4.exists()) {
                        playWithMediaPlayer(file, previewMp4, true);
                    } else {
                        activateFramePreview(file, probe.durationSeconds(), probe.videoCodec());
                    }
                });
                remuxTask.setOnFailed(ev -> {
                    if (!isStillSelected(file)) return;
                    activateFramePreview(file, probe.durationSeconds(), probe.videoCodec());
                });
                Thread t = new Thread(remuxTask, "preview-remux-worker");
                t.setDaemon(true);
                t.start();
            } else {
                activateFramePreview(file, probe.durationSeconds(), probe.videoCodec());
            }
        });

        probeTask.setOnFailed(e -> {
            logger.error("Failed to probe video: {}", file.getName(), probeTask.getException());
            infoLabel.setText("Error: Could not load " + file.getName());
        });

        Thread t = new Thread(probeTask, "ffprobe-hybrid-loader");
        t.setDaemon(true);
        t.start();
    }

    private void activateFramePreview(File file, double duration, String codec) {
        showFramePreviewMode(file);
        String codecLabel = (codec != null && !codec.isBlank())
                ? codec.toUpperCase()
                : VideoFormats.getExtension(file.getName()).toUpperCase();
        String msg = "Ready (Frame Preview: " + codecLabel + " - drag timeline/markers to inspect)";
        initializeTimelineAndWaveform(file, duration, msg);
        requestFramePreview(file, timelineControl.getStartMarker());
    }

    private void requestFramePreview(File file, double timeSeconds) {
        if (file == null || framePreviewView == null) return;
        long seq = frameRequestSeq.incrementAndGet();
        frameExecutor.submit(() -> {
            if (seq != frameRequestSeq.get() || !file.equals(framePreviewFile)) {
                return;
            }
            byte[] jpeg = VideoPreviewHelper.extractFrameJpeg(file, timeSeconds);
            if (jpeg == null || seq != frameRequestSeq.get() || !file.equals(framePreviewFile)) {
                return;
            }
            Image img = new Image(new ByteArrayInputStream(jpeg));
            Platform.runLater(() -> {
                if (file.equals(framePreviewFile) && framePreviewView != null) {
                    framePreviewView.setImage(img);
                }
            });
        });
    }

    private boolean isStillSelected(File file) {
        VideoItem current = selectedVideoSupplier.get();
        return current != null && file.equals(current.getFile());
    }

    private void initializeTimelineAndWaveform(File file, double duration, String readyMessage) {
        String filePath = file.getAbsolutePath();

        restoringMarkersSetter.accept(true);
        try {
            timelineControl.setDuration(duration);

            if (stateStore.contains(file)) {
                VolumeAnalyzer.IntroOutroResult result = stateStore.get(file);
                timelineControl.setStartMarker(result.recommendedTrimStart);
                timelineControl.setEndMarker(result.recommendedTrimEnd);
                startTimeLabel.setText("START: " + formatTime(result.recommendedTrimStart));
                endTimeLabel.setText("END: " + formatTime(result.recommendedTrimEnd));
            } else {
                timelineControl.setStartMarker(0);
                timelineControl.setEndMarker(duration);
                startTimeLabel.setText("START: 00:00");
                endTimeLabel.setText("END: " + formatTime(duration));
            }
            timelineControl.setSkipSegments(stateStore.getSkipSegments(file));
        } finally {
            restoringMarkersSetter.accept(false);
        }

        currentTimeLabel.setText("00:00 / " + formatTime(duration));

        if (waveformCache.containsKey(filePath)) {
            timelineControl.setWaveformData(waveformCache.get(filePath));
            infoLabel.setText(readyMessage);
        } else {
            infoLabel.setText("Loading waveform...");
            timelineControl.loadWaveform(filePath)
                    .thenAccept(waveformData -> Platform.runLater(() -> {
                        if (waveformData != null) {
                            waveformCache.put(filePath, waveformData);
                        }
                        infoLabel.setText(readyMessage);
                    }));
        }

        thumbnailGenerator.generateStripAsync(file, duration, 10)
                .thenAccept(imgs -> Platform.runLater(() -> {
                    if (isStillSelected(file) && imgs != null && !imgs.isEmpty()) {
                        timelineControl.setThumbnails(imgs);
                    }
                }));
    }
}
