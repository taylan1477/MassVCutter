package io.github.taylan1477.massvideocutter.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Central resolver for locating {@code ffmpeg} and {@code ffprobe} binaries across
 * explicit user settings, bundled jpackage/portable directories, and system {@code PATH}.
 */
public final class FFmpegBinaryLoader {

    private static final Logger logger = LoggerFactory.getLogger(FFmpegBinaryLoader.class);

    public record ResolvedBinaries(String ffmpegPath, String ffprobePath, String configuredSource) {}

    private static volatile ResolvedBinaries cached;

    private FFmpegBinaryLoader() {}

    public static String getFfmpegPath() {
        return getOrResolve().ffmpegPath();
    }

    public static String getFfprobePath() {
        return getOrResolve().ffprobePath();
    }

    public static void invalidateCache() {
        cached = null;
    }

    private static ResolvedBinaries getOrResolve() {
        String configured = normalizeConfigured(AppSettings.getInstance().getFfmpegPath());
        ResolvedBinaries current = cached;
        if (current != null && Objects.equals(current.configuredSource(), configured)) {
            return current;
        }
        ResolvedBinaries resolved = resolve(
                configured,
                discoverBundledBinDirs(),
                discoverSystemPathDirs(),
                isWindowsOs()
        );
        cached = resolved;
        logger.debug("Resolved binaries (ffmpeg={}, ffprobe={})", resolved.ffmpegPath(), resolved.ffprobePath());
        return resolved;
    }

    static ResolvedBinaries resolve(
            String configuredFfmpegPath,
            List<Path> bundledBinDirs,
            List<Path> systemPathDirs,
            boolean isWindows) {
        String ffmpegName = isWindows ? "ffmpeg.exe" : "ffmpeg";
        String ffprobeName = isWindows ? "ffprobe.exe" : "ffprobe";
        String normalizedConfig = normalizeConfigured(configuredFfmpegPath);

        // 1. Explicit AppSettings override (file path or directory containing ffmpeg)
        String resolvedFfmpeg = null;
        if (!normalizedConfig.isEmpty()) {
            Path explicitCandidate = resolveExplicitBinary(Path.of(normalizedConfig), ffmpegName, isWindows);
            if (explicitCandidate != null) {
                resolvedFfmpeg = explicitCandidate.toAbsolutePath().normalize().toString();
            } else {
                logger.warn("Configured ffmpegPath does not exist, falling back to auto-discovery: {}", normalizedConfig);
            }
        }

        // 2. Bundled app directories
        if (resolvedFfmpeg == null && bundledBinDirs != null) {
            Path bundled = findInDirs(bundledBinDirs, ffmpegName, isWindows);
            if (bundled != null) {
                resolvedFfmpeg = bundled.toAbsolutePath().normalize().toString();
            }
        }

        // 3. System PATH fallback
        if (resolvedFfmpeg == null && systemPathDirs != null) {
            Path onPath = findInDirs(systemPathDirs, ffmpegName, isWindows);
            if (onPath != null) {
                resolvedFfmpeg = onPath.toAbsolutePath().normalize().toString();
            }
        }

        if (resolvedFfmpeg == null) {
            resolvedFfmpeg = isWindows ? "ffmpeg" : "ffmpeg";
        }

        String resolvedFfprobe = resolveFfprobe(resolvedFfmpeg, ffprobeName, bundledBinDirs, systemPathDirs, isWindows);
        return new ResolvedBinaries(resolvedFfmpeg, resolvedFfprobe, normalizedConfig);
    }

    private static String resolveFfprobe(
            String resolvedFfmpeg,
            String ffprobeName,
            List<Path> bundledBinDirs,
            List<Path> systemPathDirs,
            boolean isWindows) {
        // 1. Exact sibling next to resolved ffmpeg
        if (resolvedFfmpeg != null && !resolvedFfmpeg.isBlank()) {
            try {
                Path ffmpegFile = Path.of(resolvedFfmpeg);
                Path parent = ffmpegFile.getParent();
                if (parent != null) {
                    Path sibling = parent.resolve(ffprobeName);
                    if (isExecutableFile(sibling, isWindows)) {
                        return sibling.toAbsolutePath().normalize().toString();
                    }
                    // Also handle Windows path lacking .exe suffix
                    if (isWindows) {
                        Path plainSibling = parent.resolve("ffprobe");
                        if (isExecutableFile(plainSibling, true)) {
                            return plainSibling.toAbsolutePath().normalize().toString();
                        }
                    }
                }
            } catch (Exception ignored) {
                // Fall through to bundled/PATH lookup
            }
        }

        // 2. Bundled directories fallback
        if (bundledBinDirs != null) {
            Path bundled = findInDirs(bundledBinDirs, ffprobeName, isWindows);
            if (bundled != null) {
                return bundled.toAbsolutePath().normalize().toString();
            }
        }

        // 3. System PATH fallback
        if (systemPathDirs != null) {
            Path onPath = findInDirs(systemPathDirs, ffprobeName, isWindows);
            if (onPath != null) {
                return onPath.toAbsolutePath().normalize().toString();
            }
        }

        return "ffprobe";
    }

    private static Path resolveExplicitBinary(Path configuredPath, String binaryName, boolean isWindows) {
        try {
            if (Files.isDirectory(configuredPath)) {
                Path inside = configuredPath.resolve(binaryName);
                return isExecutableFile(inside, isWindows) ? inside : null;
            }
            if (isExecutableFile(configuredPath, isWindows)) {
                return configuredPath;
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private static Path findInDirs(List<Path> dirs, String binaryName, boolean isWindows) {
        for (Path dir : dirs) {
            if (dir == null) {
                continue;
            }
            try {
                Path candidate = dir.resolve(binaryName);
                if (isExecutableFile(candidate, isWindows)) {
                    return candidate;
                }
            } catch (Exception ignored) {
                // Skip invalid or inaccessible entries
            }
        }
        return null;
    }

    private static boolean isExecutableFile(Path file, boolean isWindows) {
        if (file == null || !Files.isRegularFile(file)) {
            return false;
        }
        return isWindows || Files.isExecutable(file);
    }

    private static List<Path> discoverBundledBinDirs() {
        Set<Path> dirs = new LinkedHashSet<>();

        // A. jpackage launcher path property (e.g. C:\Program Files\MassVideoCutter\MassVideoCutter.exe)
        String appPath = System.getProperty("jpackage.app-path");
        addExecutableDirs(dirs, appPath);

        // B. Native launcher from ProcessHandle when not invoked directly via java.exe/javaw.exe
        try {
            ProcessHandle.current().info().command().ifPresent(cmd -> {
                String lowerName = Path.of(cmd).getFileName().toString().toLowerCase(Locale.ROOT);
                if (!lowerName.equals("java") && !lowerName.equals("java.exe")
                        && !lowerName.equals("javaw") && !lowerName.equals("javaw.exe")) {
                    addExecutableDirs(dirs, cmd);
                }
            });
        } catch (Exception ignored) {
        }

        // C. Bundled jpackage/jlink runtime (java.home is typically <installDir>/runtime)
        String javaHome = System.getProperty("java.home");
        if (javaHome != null && !javaHome.isBlank()) {
            Path jh = Path.of(javaHome).toAbsolutePath().normalize();
            Path parent = jh.getParent();
            if (parent != null) {
                dirs.add(parent.resolve("app").resolve("bin").normalize());
                dirs.add(parent.resolve("bin").normalize());
            }
            dirs.add(jh.resolve("bin").normalize());
        }

        // D. CodeSource JAR location (e.g. <installDir>/app/MassVideoCutter.jar)
        try {
            URL loc = FFmpegBinaryLoader.class.getProtectionDomain().getCodeSource() != null
                    ? FFmpegBinaryLoader.class.getProtectionDomain().getCodeSource().getLocation()
                    : null;
            if (loc != null) {
                URI uri = loc.toURI();
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    Path codePath = Path.of(uri).toAbsolutePath().normalize();
                    Path baseDir = Files.isRegularFile(codePath) ? codePath.getParent() : codePath;
                    if (baseDir != null) {
                        dirs.add(baseDir.resolve("bin").normalize());
                        if (baseDir.getParent() != null) {
                            dirs.add(baseDir.getParent().resolve("bin").normalize());
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        // E. Current working directory (portable unpack or IDE root)
        String userDir = System.getProperty("user.dir");
        if (userDir != null && !userDir.isBlank()) {
            Path wd = Path.of(userDir).toAbsolutePath().normalize();
            dirs.add(wd.resolve("app").resolve("bin").normalize());
            dirs.add(wd.resolve("bin").normalize());
        }

        return new ArrayList<>(dirs);
    }

    private static void addExecutableDirs(Set<Path> dirs, String executablePath) {
        if (executablePath == null || executablePath.isBlank()) {
            return;
        }
        try {
            Path exe = Path.of(executablePath).toAbsolutePath().normalize();
            Path exeDir = exe.getParent();
            if (exeDir != null) {
                dirs.add(exeDir.resolve("app").resolve("bin").normalize());
                dirs.add(exeDir.resolve("bin").normalize());
            }
        } catch (Exception ignored) {
        }
    }

    private static List<Path> discoverSystemPathDirs() {
        String envPath = System.getenv("PATH");
        if (envPath == null || envPath.isBlank()) {
            return List.of();
        }
        Set<Path> dirs = new LinkedHashSet<>();
        for (String entry : envPath.split(PatternQuoteSeparator.SEPARATOR_REGEX)) {
            if (entry != null && !entry.isBlank()) {
                try {
                    dirs.add(Path.of(entry.trim()));
                } catch (Exception ignored) {
                }
            }
        }
        return new ArrayList<>(dirs);
    }

    private static String normalizeConfigured(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    private static boolean isWindowsOs() {
        String os = System.getProperty("os.name", "");
        return os.toLowerCase(Locale.ROOT).contains("win");
    }

    private static final class PatternQuoteSeparator {
        private static final String SEPARATOR_REGEX = java.util.regex.Pattern.quote(File.pathSeparator);
    }
}
