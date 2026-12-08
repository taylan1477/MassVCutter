import io.github.taylan1477.massvideocutter.util.I18n;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class I18nTest {

    @Test
    void resolvesEnglishAndTurkishBundles() {
        assertEquals("File", I18n.get("menu.file", Locale.ENGLISH));
        assertEquals("Dosya", I18n.get("menu.file", Locale.forLanguageTag("tr")));

        I18n.setLanguage("tr");
        assertEquals("Ayarlar...", I18n.get("menu.settings"));

        I18n.setLanguage("en");
        assertEquals("Settings...", I18n.get("menu.settings"));
        assertEquals("unknown.key", I18n.get("unknown.key"));
    }
}
