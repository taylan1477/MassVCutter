import io.github.taylan1477.massvideocutter.core.ffmpeg.VideoPreviewHelper;
import io.github.taylan1477.massvideocutter.ui.TimelineControl;
import io.github.taylan1477.massvideocutter.ui.TrimDbBrowserController;
import io.github.taylan1477.massvideocutter.ui.VideoPreview;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.ConnectException;
import java.nio.file.Path;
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

    @Test
    void buildRemuxCommand_copiesAudioWhenCompatibleAndSkipsFaststart() {
        List<String> copyCmd = VideoPreviewHelper.buildRemuxCommand(
                "ffmpeg", new File("ep50.mkv"), Path.of("preview.mp4"), true);
        assertTrue(copyCmd.contains("-c:a") && "copy".equals(copyCmd.get(copyCmd.indexOf("-c:a") + 1)));
        assertFalse(copyCmd.contains("+faststart"));

        List<String> transcodeCmd = VideoPreviewHelper.buildRemuxCommand(
                "ffmpeg", new File("ep50.mkv"), Path.of("preview.mp4"), false);
        assertTrue(transcodeCmd.contains("-c:a") && "aac".equals(transcodeCmd.get(transcodeCmd.indexOf("-c:a") + 1)));
        assertFalse(transcodeCmd.contains("+faststart"));
    }

    @Test
    void formatCreatedDate_formatsIsoTimestampsAndHandlesEmpty() {
        assertEquals("2026-12-08 04:50", TrimDbBrowserController.formatCreatedDate("2026-12-08T04:50:12.123456"));
        assertEquals("2026-12-08", TrimDbBrowserController.formatCreatedDate("2026-12-08"));
        assertEquals("", TrimDbBrowserController.formatCreatedDate(null));
        assertEquals("", TrimDbBrowserController.formatCreatedDate("   "));
    }

    @Test
    void buildWaveformCommand_silencesStderrAndMapsPrimaryAudioOnly() {
        List<String> cmd = TimelineControl.buildWaveformCommand("ffmpeg", "hxh.mkv");

        assertTrue(cmd.contains("-v") && "error".equals(cmd.get(cmd.indexOf("-v") + 1)));
        assertTrue(cmd.contains("-map") && "0:a:0?".equals(cmd.get(cmd.indexOf("-map") + 1)));
        assertTrue(cmd.contains("-vn"));
        assertTrue(cmd.contains("-sn"));
        assertTrue(cmd.contains("-dn"));
    }
}
