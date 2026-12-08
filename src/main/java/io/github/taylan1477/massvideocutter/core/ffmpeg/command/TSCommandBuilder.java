package io.github.taylan1477.massvideocutter.core.ffmpeg.command;

import java.util.ArrayList;
import java.util.List;

public class TSCommandBuilder implements FFmpegCommandBuilder {

    @Override
    public List<String> buildCommand(String inputPath, String outputPath, String startTime, String duration) {
        return new ArrayList<>(List.of(
                "ffmpeg",
                "-y",
                "-ss", startTime,
                "-i", inputPath,
                "-t", duration,
                "-c:v", "copy",
                "-c:a", "aac", // TS format sometimes requires audio re-encoding
                "-avoid_negative_ts", "make_zero",
                outputPath
        ));
    }
}
