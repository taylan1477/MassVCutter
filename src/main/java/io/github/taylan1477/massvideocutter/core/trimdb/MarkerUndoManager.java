package io.github.taylan1477.massvideocutter.core.trimdb;

import java.io.File;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/**
 * Bounded per-session undo/redo history for timeline start/end marker edits.
 */
public class MarkerUndoManager {

    public record MarkerSnapshot(File file, double start, double end) {}

    private static final int MAX_HISTORY = 100;

    private final Deque<MarkerSnapshot> undoStack = new ArrayDeque<>();
    private final Deque<MarkerSnapshot> redoStack = new ArrayDeque<>();

    public void record(File file, double start, double end) {
        if (file == null) {
            return;
        }
        MarkerSnapshot next = new MarkerSnapshot(file, start, end);
        MarkerSnapshot top = undoStack.peek();
        if (top != null && top.file().equals(file)
                && Math.abs(top.start() - start) < 1e-6
                && Math.abs(top.end() - end) < 1e-6) {
            return;
        }
        if (undoStack.size() >= MAX_HISTORY) {
            undoStack.removeLast();
        }
        undoStack.push(next);
        redoStack.clear();
    }

    public Optional<MarkerSnapshot> undo(File currentFile, double currentStart, double currentEnd) {
        if (undoStack.isEmpty()) {
            return Optional.empty();
        }
        MarkerSnapshot prev = undoStack.pop();
        if (currentFile != null) {
            redoStack.push(new MarkerSnapshot(currentFile, currentStart, currentEnd));
        }
        return Optional.of(prev);
    }

    public Optional<MarkerSnapshot> redo(File currentFile, double currentStart, double currentEnd) {
        if (redoStack.isEmpty()) {
            return Optional.empty();
        }
        MarkerSnapshot next = redoStack.pop();
        if (currentFile != null) {
            undoStack.push(new MarkerSnapshot(currentFile, currentStart, currentEnd));
        }
        return Optional.of(next);
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    public void clear() {
        undoStack.clear();
        redoStack.clear();
    }
}
