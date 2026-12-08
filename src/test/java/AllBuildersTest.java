import io.github.taylan1477.massvideocutter.core.ffmpeg.command.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AllBuildersTest {
    private static final String TEST_INPUT = "test_video.mp4";
    private static final String TEST_OUTPUT = "output.mp4";
    private static final String START_TIME = "00:01:00";
    private static final String DURATION = "00:00:30";

    @Nested
    @DisplayName("MP4 Komut Yapısı Testleri")
    class MP4CommandTests {
        @Test
        @DisplayName("Doğrudan stream kopyalama kullanmalı")
        void shouldUseDirectStreamCopy() {
            List<String> cmd = new MP4CommandBuilder()
                    .buildCommand(TEST_INPUT, TEST_OUTPUT, START_TIME, DURATION);

            assertTrue(cmd.contains("-c") && cmd.contains("copy"),
                    "MP4 için verimli stream kopyalama (-c copy) kullanılmalı");
        }
    }

    @Nested
    @DisplayName("TS Komut Yapısı Testleri")
    class TSCommandTests {
        @Test
        @DisplayName("Audio için AAC codec kullanmalı")
        void shouldUseAACForAudio() {
            List<String> cmd = new TSCommandBuilder()
                    .buildCommand(TEST_INPUT, TEST_OUTPUT, START_TIME, DURATION);

            assertAll(
                    "TS komut yapısı kontrolü",
                    () -> assertTrue(cmd.contains("-c:a") && cmd.contains("aac"),
                            "Audio için AAC codec kullanılmalı"),
                    () -> assertTrue(cmd.contains("-c:v") && cmd.contains("copy"),
                            "Video için direkt kopyalama kullanılmalı")
            );
        }
    }

    @Nested
    @DisplayName("MKV ve Generic Komut Yapısı Testleri")
    class MKVAndGenericCommandTests {
        @Test
        @DisplayName("MKV tüm streamleri (-map 0) ve stream copy korumalı")
        void shouldPreserveAllStreamsForMkv() {
            List<String> cmd = new MKVCommandBuilder()
                    .buildCommand("test.mkv", "out.mkv", START_TIME, DURATION);

            assertAll(
                    () -> assertTrue(cmd.contains("-map") && cmd.contains("0")),
                    () -> assertTrue(cmd.contains("-c") && cmd.contains("copy")),
                    () -> assertTrue(cmd.indexOf("-ss") < cmd.indexOf("-i"))
            );
        }

        @Test
        @DisplayName("Generic builder hızlı stream copy kullanmalı")
        void shouldUseFastStreamCopyForGeneric() {
            List<String> cmd = new GenericCommandBuilder()
                    .buildCommand("test.webm", "out.webm", START_TIME, DURATION);

            assertAll(
                    () -> assertTrue(cmd.contains("-c") && cmd.contains("copy")),
                    () -> assertTrue(cmd.indexOf("-ss") < cmd.indexOf("-i"))
            );
        }
    }
}