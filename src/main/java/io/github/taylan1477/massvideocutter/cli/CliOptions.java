package io.github.taylan1477.massvideocutter.cli;

import io.github.taylan1477.massvideocutter.core.export.NonDestructiveExporter;
import io.github.taylan1477.massvideocutter.util.AppVersion;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * Immutable parsed CLI configuration for headless automation and watch-folder modes.
 */
public record CliOptions(
        boolean help,
        boolean version,
        boolean headless,
        Path inputPath,
        Path outputDir,
        Path watchDir,
        String seriesHint,
        boolean recursive,
        Boolean smartCutOverride,
        NonDestructiveExporter.ExportFormat exportFormat,
        boolean deleteSource,
        boolean dryRun,
        boolean processExisting,
        long settleMs
) {
    public static final long DEFAULT_SETTLE_MS = 2000L;

    private static final Set<String> KNOWN_CLI_FLAGS = Set.of(
            "--help", "-h",
            "--version", "-v",
            "--headless",
            "--input", "-i",
            "--output", "-o",
            "--watch", "-w",
            "--series", "-s",
            "--recursive", "-r",
            "--smart-cut",
            "--no-smart-cut",
            "--non-destructive-edl",
            "--export",
            "--delete-source",
            "--dry-run",
            "--process-existing",
            "--settle-ms"
    );

    public static boolean isCliInvocation(String[] args) {
        if (args == null || args.length == 0) {
            return false;
        }
        for (String arg : args) {
            if (arg == null || arg.isBlank()) {
                continue;
            }
            int eqIdx = arg.indexOf('=');
            String token = eqIdx > 0 ? arg.substring(0, eqIdx) : arg;
            if (KNOWN_CLI_FLAGS.contains(token) || token.startsWith("--")) {
                return true;
            }
        }
        return false;
    }

    public static CliOptions parse(String[] args) {
        boolean help = false;
        boolean version = false;
        boolean headless = false;
        Path inputPath = null;
        Path outputDir = null;
        Path watchDir = null;
        String seriesHint = null;
        boolean recursive = false;
        Boolean smartCutOverride = null;
        NonDestructiveExporter.ExportFormat exportFormat = null;
        boolean deleteSource = false;
        boolean dryRun = false;
        boolean processExisting = false;
        long settleMs = DEFAULT_SETTLE_MS;

        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                String raw = args[i];
                if (raw == null || raw.isBlank()) {
                    continue;
                }

                String flag = raw;
                String inlineValue = null;
                int eqIdx = raw.indexOf('=');
                if (eqIdx > 0 && raw.startsWith("-")) {
                    flag = raw.substring(0, eqIdx);
                    inlineValue = raw.substring(eqIdx + 1);
                }

                switch (flag) {
                    case "-h", "--help" -> help = true;
                    case "-v", "--version" -> version = true;
                    case "--headless" -> headless = true;
                    case "-r", "--recursive" -> recursive = true;
                    case "--smart-cut" -> smartCutOverride = Boolean.TRUE;
                    case "--no-smart-cut" -> smartCutOverride = Boolean.FALSE;
                    case "--non-destructive-edl" -> exportFormat = NonDestructiveExporter.ExportFormat.MPV_EDL;
                    case "--delete-source" -> deleteSource = true;
                    case "--dry-run" -> dryRun = true;
                    case "--process-existing" -> processExisting = true;
                    case "-i", "--input" -> {
                        String val = inlineValue != null ? inlineValue : requireValue(args, ++i, flag);
                        inputPath = Path.of(val);
                    }
                    case "-o", "--output" -> {
                        String val = inlineValue != null ? inlineValue : requireValue(args, ++i, flag);
                        outputDir = Path.of(val);
                    }
                    case "-w", "--watch" -> {
                        String val = inlineValue != null ? inlineValue : requireValue(args, ++i, flag);
                        watchDir = Path.of(val);
                    }
                    case "-s", "--series" -> {
                        String val = inlineValue != null ? inlineValue : requireValue(args, ++i, flag);
                        seriesHint = val.trim();
                    }
                    case "--export" -> {
                        String val = inlineValue != null ? inlineValue : requireValue(args, ++i, flag);
                        exportFormat = parseExportFormat(val);
                    }
                    case "--settle-ms" -> {
                        String val = inlineValue != null ? inlineValue : requireValue(args, ++i, flag);
                        try {
                            settleMs = Long.parseLong(val.trim());
                        } catch (NumberFormatException ex) {
                            throw new IllegalArgumentException("Invalid integer for --settle-ms: " + val);
                        }
                        if (settleMs < 0) {
                            throw new IllegalArgumentException("--settle-ms must be >= 0");
                        }
                    }
                    default -> throw new IllegalArgumentException("Unknown option: " + raw);
                }
            }
        }

        if (!help && !version) {
            if (watchDir == null && inputPath == null) {
                throw new IllegalArgumentException(
                        "Specify either --input <file-or-dir> or --watch <dir> (or --help).");
            }
            if (watchDir != null && inputPath != null) {
                throw new IllegalArgumentException(
                        "Cannot combine --watch and --input in the same invocation.");
            }
        }

        return new CliOptions(
                help,
                version,
                headless,
                inputPath,
                outputDir,
                watchDir,
                seriesHint,
                recursive,
                smartCutOverride,
                exportFormat,
                deleteSource,
                dryRun,
                processExisting,
                settleMs
        );
    }

    private static String requireValue(String[] args, int valueIndex, String flag) {
        if (valueIndex >= args.length || args[valueIndex] == null || args[valueIndex].isBlank()) {
            throw new IllegalArgumentException("Missing value for option: " + flag);
        }
        return args[valueIndex];
    }

    private static NonDestructiveExporter.ExportFormat parseExportFormat(String value) {
        String norm = value != null ? value.trim().toLowerCase(Locale.ROOT) : "";
        return switch (norm) {
            case "mpv", "mpv-edl", "edl" -> NonDestructiveExporter.ExportFormat.MPV_EDL;
            case "kodi", "kodi-edl" -> NonDestructiveExporter.ExportFormat.KODI_EDL;
            case "jellyfin", "jellyfin-json" -> NonDestructiveExporter.ExportFormat.JELLYFIN_JSON;
            case "chapters", "mkv-chapters", "mkv-xml", "xml" ->
                    NonDestructiveExporter.ExportFormat.MKV_CHAPTER_XML;
            default -> throw new IllegalArgumentException(
                    "Unsupported --export format '" + value
                            + "'. Valid: mpv-edl, kodi-edl, jellyfin-json, mkv-chapters");
        };
    }

    public static String usageText() {
        return """
                %s Headless CLI (v%s)
                Run without arguments to launch the desktop GUI.

                USAGE:
                  MassVideoCutter --headless --input <file|dir> [options]
                  MassVideoCutter --watch <dir> [options]

                MODES:
                  -h, --help                 Show this help message and exit
                  -v, --version              Print version and exit
                      --headless             Run without JavaFX GUI (implied by --input / --watch)
                  -i, --input <path>         Input video file or directory for batch processing
                  -w, --watch <dir>          Watch directory continuously for completed downloads

                OPTIONS:
                  -o, --output <dir>         Target directory for trimmed videos or sidecar exports
                  -s, --series <title>       Series hint for TrimDB / AniSkip matching
                  -r, --recursive            Scan subdirectories when --input points to a directory
                      --smart-cut            Force keyframe-accurate Smart Cut enabled
                      --no-smart-cut         Disable Smart Cut (pure stream copy)
                      --non-destructive-edl  Write mpv EDL (.edl) sidecar instead of trimming video
                      --export <format>      Non-destructive export: mpv-edl | kodi-edl | jellyfin-json | mkv-chapters
                      --delete-source        Delete original video after a successful physical trim
                      --dry-run              Run auto-detection only without cutting or writing files
                      --process-existing     In --watch mode, process existing videos on startup
                      --settle-ms <ms>       Wait time for file size stability in --watch mode (default: 2000)

                EXAMPLES (Plex / qBittorrent / Sonarr):
                  # qBittorrent post-download hook (Physical Smart Cut into Plex library folder):
                  MassVideoCutter --headless -i "%F" -o "D:\\Plex\\Anime" --smart-cut

                  # Watch folder daemon (At ve Unut -> wait for download completion -> trim into Plex):
                  MassVideoCutter --watch "D:\\Downloads\\Anime" -o "D:\\Plex\\Anime" --smart-cut --delete-source

                  # Non-destructive 4K remux sidecar export:
                  MassVideoCutter --headless -i "D:\\Plex\\Anime" --recursive --export jellyfin-json
                """.formatted(AppVersion.APP_NAME, AppVersion.CURRENT);
    }
}
