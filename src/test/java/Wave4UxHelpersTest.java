import io.github.taylan1477.massvideocutter.ui.TrimDbBrowserController;
import io.github.taylan1477.massvideocutter.ui.VideoPreview;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Wave4UxHelpersTest {

    @Test
    void formatFriendlyError_handlesConnectExceptionWithoutNull() {
        String message = TrimDbBrowserController.formatFriendlyError(
                "Search failed",
                new RuntimeException(new ConnectException("Connection refused"))
        );

        assertNotNull(message);
        assertFalse(message.toLowerCase().contains(": null"));
        assertTrue(message.contains("Cannot connect to TrimDB server"));
    }

    @Test
    void formatFriendlyError_handlesNullMessageGracefully() {
        String message = TrimDbBrowserController.formatFriendlyError("Search failed", new RuntimeException());

        assertNotNull(message);
        assertFalse(message.endsWith(": null"));
        assertTrue(message.contains("Server unreachable"));
    }

    @Test
    void buildPreviewCommand_placesSsBeforeInputAndUsesStreamCopy() {
        List<String> cmd = VideoPreview.buildPreviewCommand(
                "ffmpeg",
                "episode.mkv",
                "preview.mp4",
                12.5,
                105.0
        );

        int ssIndex = cmd.indexOf("-ss");
        int inputIndex = cmd.indexOf("-i");
        int copyIndex = cmd.indexOf("-c");
        int avoidIndex = cmd.indexOf("-avoid_negative_ts");

        assertTrue(ssIndex > 0, "Expected -ss flag");
        assertTrue(inputIndex > ssIndex, "Expected -ss before -i for fast seek");
        assertEquals("12.500", cmd.get(ssIndex + 1));
        assertTrue(copyIndex > inputIndex && "copy".equals(cmd.get(copyIndex + 1)));
        assertTrue(avoidIndex > copyIndex && "make_zero".equals(cmd.get(avoidIndex + 1)));
    }
}
