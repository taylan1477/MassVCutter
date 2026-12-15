package io.github.taylan1477.massvideocutter.util;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * Application settings with Jackson JSON persistence.
 * Stored at ~/.massvideocutter/config.json
 */
public class AppSettings {

    private static final Logger logger = LoggerFactory.getLogger(AppSettings.class);
    private static final Path CONFIG_DIR = Path.of(System.getProperty("user.home"), ".massvideocutter");
    private static final Path CONFIG_FILE = CONFIG_DIR.resolve("config.json");
    private static final String DEFAULT_TRIMDB_URL = "http://localhost:8081";

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .enable(SerializationFeature.INDENT_OUTPUT);

    private static AppSettings instance;

    private String outputDirectory = "";
    private String ffmpegPath = "";
    private String lastOpenedDirectory = "";
    private String trimDbBaseUrl = DEFAULT_TRIMDB_URL;
    private String authToken = "";
    private String userDisplayName = "";
    private String userEmail = "";
    private String language = "en";
    private String malClientId = "";
    private boolean smartCutEnabled = true;
    private boolean suppressTrimDbPrompt = false;

    private AppSettings() {}

    public static synchronized AppSettings getInstance() {
        if (instance == null) {
            instance = new AppSettings();
            instance.load();
        }
        return instance;
    }

    /**
     * Get the output path for a trimmed video.
     */
    public String getOutputPath(String inputPath) {
        File inputFile = new File(inputPath);
        String baseName = inputFile.getName();
        int dotIdx = baseName.lastIndexOf('.');
        String nameWithoutExt = dotIdx > 0 ? baseName.substring(0, dotIdx) : baseName;
        String ext = dotIdx > 0 ? baseName.substring(dotIdx) : ".mp4";

        File targetDir;
        String baseTargetName;

        if (outputDirectory != null && !outputDirectory.isEmpty()) {
            targetDir = new File(outputDirectory);
            if (!targetDir.exists()) targetDir.mkdirs();
            baseTargetName = nameWithoutExt + "_trimmed";
        } else {
            targetDir = inputFile.getParentFile();
            baseTargetName = nameWithoutExt + "_cut";
        }

        File outFile = new File(targetDir, baseTargetName + ext);
        int counter = 1;
        while (outFile.exists()) {
            outFile = new File(targetDir, baseTargetName + "_" + counter + ext);
            counter++;
        }

        return outFile.getAbsolutePath();
    }

    public void save() {
        saveTo(CONFIG_FILE);
    }

    public void saveTo(Path configFile) {
        try {
            Path parent = configFile.getParent();
            if (parent != null && !Files.exists(parent)) {
                Files.createDirectories(parent);
                setOwnerOnlyDirPermissions(parent);
            }
            SettingsData data = new SettingsData(
                    outputDirectory,
                    ffmpegPath,
                    lastOpenedDirectory,
                    trimDbBaseUrl,
                    authToken,
                    userDisplayName,
                    userEmail,
                    language,
                    malClientId,
                    smartCutEnabled,
                    suppressTrimDbPrompt
            );
            Path tmpFile = configFile.resolveSibling(configFile.getFileName() + ".tmp");
            MAPPER.writeValue(tmpFile.toFile(), data);
            setOwnerOnlyFilePermissions(tmpFile);
            Files.move(tmpFile, configFile, StandardCopyOption.REPLACE_EXISTING);
            setOwnerOnlyFilePermissions(configFile);
            logger.info("Settings saved to: {}", configFile);
        } catch (IOException e) {
            logger.error("Failed to save settings", e);
        }
    }

    private static void setOwnerOnlyDirPermissions(Path dir) {
        try {
            Files.setPosixFilePermissions(dir, EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE
            ));
        } catch (UnsupportedOperationException | IOException ignored) {
        }
    }

    private static void setOwnerOnlyFilePermissions(Path file) {
        try {
            Files.setPosixFilePermissions(file, EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE
            ));
        } catch (UnsupportedOperationException | IOException ignored) {
        }
    }

    public void load() {
        loadFrom(CONFIG_FILE);
    }

    public void loadFrom(Path configFile) {
        if (!Files.exists(configFile)) {
            logger.debug("No config file found, using defaults");
            return;
        }
        try {
            SettingsData data = MAPPER.readValue(configFile.toFile(), SettingsData.class);
            if (data != null) {
                setOutputDirectory(data.outputDirectory);
                setFfmpegPath(data.ffmpegPath);
                setLastOpenedDirectory(data.lastOpenedDirectory);
                setTrimDbBaseUrl(data.trimDbBaseUrl);
                setAuthToken(data.authToken);
                setUserDisplayName(data.userDisplayName);
                setUserEmail(data.userEmail);
                setLanguage(data.language);
                setMalClientId(data.malClientId);
                setSmartCutEnabled(data.smartCutEnabled);
                setSuppressTrimDbPrompt(data.suppressTrimDbPrompt);
            }
            logger.info("Settings loaded from: {}", configFile);
        } catch (IOException e) {
            logger.error("Failed to load settings", e);
        }
    }

    public boolean isLoggedIn() {
        return authToken != null && !authToken.isBlank();
    }

    public void clearAuth() {
        this.authToken = "";
        this.userDisplayName = "";
        this.userEmail = "";
    }

    public String getOutputDirectory() { return outputDirectory; }
    public void setOutputDirectory(String dir) { this.outputDirectory = dir != null ? dir : ""; }

    public String getFfmpegPath() { return ffmpegPath; }
    public void setFfmpegPath(String path) {
        this.ffmpegPath = path != null ? path : "";
        FFmpegBinaryLoader.invalidateCache();
    }

    public String getLastOpenedDirectory() { return lastOpenedDirectory; }
    public void setLastOpenedDirectory(String dir) { this.lastOpenedDirectory = dir != null ? dir : ""; }

    public String getTrimDbBaseUrl() {
        return (trimDbBaseUrl == null || trimDbBaseUrl.isBlank()) ? DEFAULT_TRIMDB_URL : trimDbBaseUrl;
    }
    public void setTrimDbBaseUrl(String trimDbBaseUrl) {
        if (trimDbBaseUrl == null || trimDbBaseUrl.isBlank()) {
            this.trimDbBaseUrl = DEFAULT_TRIMDB_URL;
            return;
        }
        String candidate = trimDbBaseUrl.trim();
        try {
            URI uri = URI.create(candidate);
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
            boolean isLoopback = "127.0.0.1".equals(host) || "localhost".equals(host);
            if (uri.getRawUserInfo() == null
                    && ("https".equals(scheme) || ("http".equals(scheme) && isLoopback))) {
                this.trimDbBaseUrl = candidate.endsWith("/")
                        ? candidate.substring(0, candidate.length() - 1)
                        : candidate;
                return;
            }
        } catch (Exception ignored) {
        }
        logger.warn("Rejected unsafe TrimDB server URL '{}', keeping '{}'", candidate, this.trimDbBaseUrl);
    }

    public String getAuthToken() { return authToken; }
    public void setAuthToken(String authToken) { this.authToken = authToken != null ? authToken : ""; }

    public String getUserDisplayName() { return userDisplayName; }
    public void setUserDisplayName(String userDisplayName) { this.userDisplayName = userDisplayName != null ? userDisplayName : ""; }

    public String getUserEmail() { return userEmail; }
    public void setUserEmail(String userEmail) { this.userEmail = userEmail != null ? userEmail : ""; }

    public String getLanguage() { return (language == null || language.isBlank()) ? "en" : language; }
    public void setLanguage(String language) {
        this.language = (language != null && language.equalsIgnoreCase("tr")) ? "tr" : "en";
        I18n.setLanguage(this.language);
    }

    public String getMalClientId() { return malClientId != null ? malClientId : ""; }
    public void setMalClientId(String malClientId) { this.malClientId = malClientId != null ? malClientId.trim() : ""; }

    public boolean isSmartCutEnabled() { return smartCutEnabled; }
    public void setSmartCutEnabled(boolean smartCutEnabled) { this.smartCutEnabled = smartCutEnabled; }

    public boolean isSuppressTrimDbPrompt() { return suppressTrimDbPrompt; }
    public void setSuppressTrimDbPrompt(boolean suppressTrimDbPrompt) { this.suppressTrimDbPrompt = suppressTrimDbPrompt; }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class SettingsData {
        public String outputDirectory = "";
        public String ffmpegPath = "";
        public String lastOpenedDirectory = "";
        public String trimDbBaseUrl = DEFAULT_TRIMDB_URL;
        public String authToken = "";
        public String userDisplayName = "";
        public String userEmail = "";
        public String language = "en";
        public String malClientId = "";
        public boolean smartCutEnabled = true;
        public boolean suppressTrimDbPrompt = false;

        public SettingsData() {}

        SettingsData(String outputDirectory, String ffmpegPath, String lastOpenedDirectory,
                     String trimDbBaseUrl, String authToken, String userDisplayName, String userEmail,
                     String language, String malClientId, boolean smartCutEnabled, boolean suppressTrimDbPrompt) {
            this.outputDirectory = outputDirectory;
            this.ffmpegPath = ffmpegPath;
            this.lastOpenedDirectory = lastOpenedDirectory;
            this.trimDbBaseUrl = trimDbBaseUrl;
            this.authToken = authToken;
            this.userDisplayName = userDisplayName;
            this.userEmail = userEmail;
            this.language = language;
            this.malClientId = malClientId;
            this.smartCutEnabled = smartCutEnabled;
            this.suppressTrimDbPrompt = suppressTrimDbPrompt;
        }
    }
}
