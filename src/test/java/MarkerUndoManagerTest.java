import io.github.taylan1477.massvideocutter.core.trimdb.MarkerUndoManager;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.*;

class MarkerUndoManagerTest {

    @Test
    void undoAndRedoRestorePreviousSnapshotsAndClearRedoOnNewEdit() {
        MarkerUndoManager manager = new MarkerUndoManager();
        File file = new File("ep01.mkv");

        manager.record(file, 0.0, 1400.0);
        manager.record(file, 85.0, 1400.0);

        var undo1 = manager.undo(file, 90.0, 1340.0);
        assertTrue(undo1.isPresent());
        assertEquals(85.0, undo1.get().start());
        assertTrue(manager.canRedo());

        var redo1 = manager.redo(file, undo1.get().start(), undo1.get().end());
        assertTrue(redo1.isPresent());
        assertEquals(90.0, redo1.get().start());
        assertEquals(1340.0, redo1.get().end());

        // New edit clears redo stack
        manager.undo(file, 90.0, 1340.0);
        assertTrue(manager.canRedo());
        manager.record(file, 45.0, 1340.0);
        assertFalse(manager.canRedo());
    }
}
