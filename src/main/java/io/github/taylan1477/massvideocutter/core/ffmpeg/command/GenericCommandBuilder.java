package io.github.taylan1477.massvideocutter.core.ffmpeg.command;

import java.util.ArrayList;
import java.util.List;

/**
 * Universal stream-copy builder for general video containers (AVI, WEBM, WMV, FLV, MPG, 3GP, OGV, etc.).
 */
public class GenericCommandBuilder implements FFmpegCommandBuilder {

    @Override
    public List<String> buildCommand(String inputPath, String outputPath, String startTime, String duration) {
        return new ArrayList<>(List.of(
                "ffmpeg",
                "-y",
                "-ss", startTime,
                "-i", inputPath,
                "-t", duration,
                "-c", "copy",
                "-avoid_negative_ts", "make_zero",
                outputPath
        ));
    }
}
