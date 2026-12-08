package io.github.taylan1477.massvideocutter.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.Objects;
import java.util.Optional;

/**
 * Trim strategy that detects intro/outro boundaries from sidecar or embedded subtitles.
 */
public class SubtitleDetectStrategy implements TrimStrategy {

    private static final Logger logger = LoggerFactory.getLogger(SubtitleDetectStrategy.class);

    private final TrimFacade trimFacade;
    private final SubtitleDetector subtitleDetector;

    public SubtitleDetectStrategy(TrimFacade trimFacade) {
        this(trimFacade, new SubtitleDetector());
    }

    public SubtitleDetectStrategy(TrimFacade trimFacade, SubtitleDetector subtitleDetector) {
        this.trimFacade = Objects.requireNonNull(trimFacade, "trimFacade must not be null");
        this.subtitleDetector = Objects.requireNonNull(subtitleDetector, "subtitleDetector must not be null");
    }

    @Override
    public boolean trim(String inputPath, String outputPath, double startTime, double endTime) {
        if (inputPath == null || inputPath.isBlank() || outputPath == null || outputPath.isBlank()) {
            logger.error("Input or output path cannot be null or blank");
            return false;
        }

        if (endTime > startTime && startTime > 0) {
            logger.info("SubtitleDetectStrategy using explicit bounds: {}s - {}s", startTime, endTime);
            return trimFacade.trimVideo(inputPath, outputPath, startTime, endTime);
        }

        double videoDuration = resolveVideoDuration(inputPath, endTime);
        Optional<VolumeAnalyzer.IntroOutroResult> detected =
                subtitleDetector.detectIntroOutro(new File(inputPath), videoDuration);

        if (detected.isEmpty()) {
            logger.warn("No intro/outro detected from subtitles for: {}", inputPath);
            return false;
        }

        VolumeAnalyzer.IntroOutroResult result = detected.get();
        if (result.recommendedTrimEnd <= result.recommendedTrimStart) {
            logger.warn("Invalid subtitle trim bounds ({}s - {}s) for: {}",
                    result.recommendedTrimStart, result.recommendedTrimEnd, inputPath);
            return false;
        }

        logger.info("SubtitleDetectStrategy trim: {}s - {}s",
                result.recommendedTrimStart, result.recommendedTrimEnd);
        return trimFacade.trimVideo(inputPath, outputPath, result.recommendedTrimStart, result.recommendedTrimEnd);
    }

    private double resolveVideoDuration(String inputPath, double fallbackDuration) {
        try {
            double probed = VolumeAnalyzer.getVideoDuration(inputPath);
            if (probed > 0) {
                return probed;
            }
        } catch (Exception e) {
            logger.debug("Could not probe video duration for {}: {}", inputPath, e.getMessage());
        }
        return fallbackDuration > 0 ? fallbackDuration : 0.0;
    }
}
