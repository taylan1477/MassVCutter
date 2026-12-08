package io.github.taylan1477.massvideocutter.core.ffmpeg;

import io.github.taylan1477.massvideocutter.core.ffmpeg.command.FFmpegCommandBuilder;
import io.github.taylan1477.massvideocutter.core.ffmpeg.command.GenericCommandBuilder;
import io.github.taylan1477.massvideocutter.core.ffmpeg.command.MKVCommandBuilder;
import io.github.taylan1477.massvideocutter.core.ffmpeg.command.MP4CommandBuilder;
import io.github.taylan1477.massvideocutter.core.ffmpeg.command.TSCommandBuilder;
import io.github.taylan1477.massvideocutter.util.VideoFormats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

public class FFmpegCommandFactory {

    private static final Logger logger = LoggerFactory.getLogger(FFmpegCommandFactory.class);

    public static FFmpegCommandBuilder getBuilder(String extension) {
        if (extension == null) {
            throw new IllegalArgumentException("File extension cannot be null");
        }
        String normalized = extension.startsWith(".") ? extension.substring(1) : extension;
        normalized = normalized.toLowerCase(Locale.ROOT).trim();
        logger.debug("Factory called with extension: {}", normalized);

        return switch (normalized) {
            case "mp4", "m4v", "mov" -> new MP4CommandBuilder();
            case "mkv" -> new MKVCommandBuilder();
            case "ts", "m2ts", "mts" -> new TSCommandBuilder();
            default -> {
                if (VideoFormats.isSupportedExtension(normalized)) {
                    yield new GenericCommandBuilder();
                }
                throw new UnsupportedOperationException("Unsupported format: " + extension);
            }
        };
    }
}