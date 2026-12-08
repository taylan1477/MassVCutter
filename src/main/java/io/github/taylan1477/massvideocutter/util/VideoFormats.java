package io.github.taylan1477.massvideocutter.util;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Central registry of supported video formats across UI, FFmpeg pipeline, and EpisodeMatcher.
 */
public final class VideoFormats {

    public static final List<String> EXTENSIONS = List.of(
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm",
            "ts", "m2ts", "mts", "m4v", "mpg", "mpeg",
            "3gp", "3g2", "ogv", "vob", "asf", "f4v", "divx", "rmvb", "mxf"
    );

    private static final Set<String> EXTENSION_SET = Set.copyOf(EXTENSIONS);

    private VideoFormats() {}

    public static String getExtension(String pathOrFilename) {
        if (pathOrFilename == null || pathOrFilename.isBlank()) {
            return "";
        }
        String name = new File(pathOrFilename).getName();
        int lastDot = name.lastIndexOf('.');
        if (lastDot < 0 || lastDot == name.length() - 1) {
            return "";
        }
        return name.substring(lastDot + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean isSupportedExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            return false;
        }
        String normalized = extension.startsWith(".") ? extension.substring(1) : extension;
        return EXTENSION_SET.contains(normalized.toLowerCase(Locale.ROOT));
    }

    public static boolean isVideoFile(File file) {
        if (file == null || !file.isFile()) {
            return false;
        }
        return isSupportedExtension(getExtension(file.getName()));
    }

    public static List<String> getFileChooserPatterns() {
        return EXTENSIONS.stream().map(ext -> "*." + ext).toList();
    }

    public static String stripVideoExtension(String filename) {
        if (filename == null) {
            return "";
        }
        String ext = getExtension(filename);
        if (isSupportedExtension(ext)) {
            return filename.substring(0, filename.length() - ext.length() - 1);
        }
        return filename;
    }
}
