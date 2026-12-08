import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegCommandFactory;
import io.github.taylan1477.massvideocutter.core.ffmpeg.command.FFmpegCommandBuilder;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;

class FFmpegCommandFactoryTest {

    @DisplayName("Format Uzantısına Göre Doğru Builder Döndürme")
    @ParameterizedTest(name = "[{index}] {0} uzantısı → {1}")
    @CsvSource({
            "mp4, MP4CommandBuilder",
            "m4v, MP4CommandBuilder",
            "mov, MP4CommandBuilder",
            "mkv, MKVCommandBuilder",
            "MKV, MKVCommandBuilder",
            "ts, TSCommandBuilder",
            "m2ts, TSCommandBuilder",
            "avi, GenericCommandBuilder",
            "webm, GenericCommandBuilder",
            "wmv, GenericCommandBuilder",
            "flv, GenericCommandBuilder",
            "MP4, MP4CommandBuilder",
            "mP4, MP4CommandBuilder",
            ".mkv, MKVCommandBuilder"
    })
    void shouldReturnCorrectBuilderForExtension(String extension, String expectedBuilder) {
        FFmpegCommandBuilder builder = FFmpegCommandFactory.getBuilder(extension);

        assertEquals(expectedBuilder, builder.getClass().getSimpleName(),
                extension + " uzantısı için " + expectedBuilder + " bekleniyor");
    }

    @Test
    @DisplayName("Desteklenmeyen Format İçin Hata Fırlatma")
    void shouldThrowForUnsupportedFormats() {
        String[] unsupportedFormats = {"txt", "pdf", "jpg", "exe", ""};

        for (String format : unsupportedFormats) {
            assertThrows(UnsupportedOperationException.class, () ->
                            FFmpegCommandFactory.getBuilder(format),
                    format + " desteklenmeyen format olmalı");
        }
    }

    @Nested
    @DisplayName("Özel Durum Testleri")
    class SpecialCasesTest {

        @Test
        @DisplayName("Null uzantı için IllegalArgumentException fırlatmalı")
        void shouldThrowIllegalArgumentExceptionForNullExtension() {
            IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                    () -> FFmpegCommandFactory.getBuilder(null));

            assertEquals("File extension cannot be null", exception.getMessage());
        }

        @Test
        @DisplayName("Boş Uzantı İçin Hata")
        void shouldThrowOnEmptyExtension() {
            assertThrows(UnsupportedOperationException.class, () ->
                    FFmpegCommandFactory.getBuilder(""));
        }
    }
}