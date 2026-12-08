package io.github.taylan1477.massvideocutter.util;

import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

/**
 * Lightweight TR/EN ResourceBundle localization helper.
 */
public final class I18n {

    private static final String BUNDLE_BASE = "io.github.taylan1477.massvideocutter.i18n.messages";
    private static Locale currentLocale = Locale.ENGLISH;

    private I18n() {}

    public static synchronized void setLanguage(String langCode) {
        if ("tr".equalsIgnoreCase(langCode)) {
            currentLocale = Locale.forLanguageTag("tr");
        } else {
            currentLocale = Locale.ENGLISH;
        }
    }

    public static synchronized Locale getCurrentLocale() {
        return currentLocale;
    }

    public static String get(String key) {
        return get(key, currentLocale);
    }

    public static String get(String key, Locale locale) {
        try {
            ResourceBundle bundle = ResourceBundle.getBundle(BUNDLE_BASE, locale);
            return bundle.getString(key);
        } catch (MissingResourceException e) {
            return key;
        }
    }
}
