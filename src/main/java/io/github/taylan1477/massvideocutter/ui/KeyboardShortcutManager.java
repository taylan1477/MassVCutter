package io.github.taylan1477.massvideocutter.ui;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.MenuBar;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.DoubleConsumer;

/**
 * Registers global keyboard shortcuts on the main JavaFX Scene.
 */
public class KeyboardShortcutManager {

    private static final Logger logger = LoggerFactory.getLogger(KeyboardShortcutManager.class);

    public record Actions(
            Runnable onPlayPause,
            Runnable onSingleTrim,
            Runnable onBatchTrim,
            Runnable onSetStart,
            Runnable onSetEnd,
            DoubleConsumer onSeekRelative,
            Runnable onRemoveSelected,
            Runnable onUndo,
            Runnable onRedo
    ) {}

    public void attach(MenuBar menuBar, Actions actions) {
        Platform.runLater(() -> {
            Scene scene = menuBar.getScene();
            if (scene == null) return;

            scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if (scene.getFocusOwner() instanceof TextField) return;

                boolean shift = event.isShiftDown();
                if (event.isControlDown()) {
                    if (event.getCode() == KeyCode.Z) {
                        if (shift) {
                            if (actions.onRedo() != null) actions.onRedo().run();
                        } else {
                            if (actions.onUndo() != null) actions.onUndo().run();
                        }
                        event.consume();
                        return;
                    }
                    if (event.getCode() == KeyCode.Y) {
                        if (actions.onRedo() != null) actions.onRedo().run();
                        event.consume();
                        return;
                    }
                }
                switch (event.getCode()) {
                    case SPACE -> {
                        actions.onPlayPause().run();
                        event.consume();
                    }
                    case ENTER -> {
                        if (shift) {
                            actions.onSingleTrim().run();
                        } else {
                            actions.onBatchTrim().run();
                        }
                        event.consume();
                    }
                    case W -> {
                        actions.onSetStart().run();
                        event.consume();
                    }
                    case S -> {
                        if (!event.isControlDown()) {
                            actions.onSetEnd().run();
                            event.consume();
                        }
                    }
                    case A -> {
                        if (!event.isControlDown()) {
                            actions.onSeekRelative().accept(shift ? -30 : -5);
                            event.consume();
                        }
                    }
                    case D -> {
                        actions.onSeekRelative().accept(shift ? 30 : 5);
                        event.consume();
                    }
                    case LEFT -> {
                        actions.onSeekRelative().accept(shift ? -30 : -5);
                        event.consume();
                    }
                    case RIGHT -> {
                        actions.onSeekRelative().accept(shift ? 30 : 5);
                        event.consume();
                    }
                    case Q, DELETE -> {
                        actions.onRemoveSelected().run();
                        event.consume();
                    }
                    default -> {}
                }
            });

            logger.info("Keyboard shortcuts registered");
        });
    }
}
