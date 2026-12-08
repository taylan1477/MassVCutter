package io.github.taylan1477.massvideocutter.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Trim strategy that detects intro/outro scene-cut boundaries using {@link SceneDetector},
 * or uses explicit start/end bounds when provided.
 */
public class SceneDetectStrategy implements TrimStrategy {

    private static final Logger logger = LoggerFactory.getLogger(SceneDetectStrategy.class);

    private final TrimFacade trimFacade;
    private final SceneDetector sceneDetector;

    public SceneDetectStrategy(TrimFacade trimFacade) {
        this(trimFacade, new SceneDetector());
    }

    public SceneDetectStrategy(TrimFacade trimFacade, SceneDetector sceneDetector) {
        this.trimFacade = trimFacade;
        this.sceneDetector = sceneDetector != null ? sceneDetector : new SceneDetector();
    }

    @Override
    public boolean trim(String inputPath, String outputPath, double startTime, double endTime) {
        if (trimFacade == null || inputPath == null || inputPath.isBlank()
                || outputPath == null || outputPath.isBlank()) {
            logger.error("Invalid trim arguments for SceneDetectStrategy");
            return false;
        }

        if (startTime > 0 || (endTime > 0 && endTime > startTime)) {
            logger.info("Using explicit trim bounds: {}s - {}s", startTime, endTime);
            return trimFacade.trimVideo(inputPath, outputPath, startTime, endTime);
        }

        try {
            VolumeAnalyzer.IntroOutroResult result = sceneDetector.detectIntroOutro(inputPath);
            if (result == null) {
                logger.warn("Scene detection returned null for: {}", inputPath);
                return false;
            }

            double trimStart = result.recommendedTrimStart;
            double trimEnd = result.recommendedTrimEnd;

            if (!Double.isFinite(trimStart) || !Double.isFinite(trimEnd)
                    || trimStart < 0.0 || trimEnd <= trimStart
                    || (result.videoDuration > 0.0 && trimEnd > result.videoDuration)) {
                logger.warn("Scene detection yielded invalid bounds [{} - {}] for: {}",
                        trimStart, trimEnd, inputPath);
                return false;
            }

            logger.info("Scene detect trim: {}s - {}s", trimStart, trimEnd);
            return trimFacade.trimVideo(inputPath, outputPath, trimStart, trimEnd);
        } catch (Exception e) {
            logger.error("Scene detection trim failed for: {}", inputPath, e);
            return false;
        }
    }
}
