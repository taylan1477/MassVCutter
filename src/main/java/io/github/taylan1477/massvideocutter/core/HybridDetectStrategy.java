package io.github.taylan1477.massvideocutter.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Trim strategy backed by {@link HybridAutoDetector}'s multi-source waterfall pipeline.
 */
public class HybridDetectStrategy implements TrimStrategy {

    private static final Logger logger = LoggerFactory.getLogger(HybridDetectStrategy.class);

    private final TrimFacade trimFacade;
    private final HybridAutoDetector detector;
    private final Supplier<BufferedImage> introRefSupplier;
    private final Supplier<BufferedImage> outroRefSupplier;

    public HybridDetectStrategy(
            TrimFacade trimFacade,
            Supplier<BufferedImage> introRefSupplier,
            Supplier<BufferedImage> outroRefSupplier) {
        this(trimFacade, new HybridAutoDetector(), introRefSupplier, outroRefSupplier);
    }

    public HybridDetectStrategy(
            TrimFacade trimFacade,
            HybridAutoDetector detector,
            Supplier<BufferedImage> introRefSupplier,
            Supplier<BufferedImage> outroRefSupplier) {
        this.trimFacade = Objects.requireNonNull(trimFacade, "trimFacade must not be null");
        this.detector = Objects.requireNonNull(detector, "detector must not be null");
        this.introRefSupplier = introRefSupplier != null ? introRefSupplier : () -> null;
        this.outroRefSupplier = outroRefSupplier != null ? outroRefSupplier : () -> null;
    }

    @Override
    public boolean trim(String inputPath, String outputPath, double startTime, double endTime) {
        if (inputPath == null || inputPath.isBlank() || outputPath == null || outputPath.isBlank()) {
            logger.error("Input or output path cannot be null or blank");
            return false;
        }

        if (endTime > startTime && startTime > 0) {
            logger.info("HybridDetectStrategy using explicit bounds: {}s - {}s", startTime, endTime);
            return trimFacade.trimVideo(inputPath, outputPath, startTime, endTime);
        }

        double duration = resolveVideoDuration(inputPath, endTime);
        Optional<HybridAutoDetector.DetectionOutcome> outcome = detector.detect(
                new File(inputPath),
                duration,
                null,
                introRefSupplier.get(),
                outroRefSupplier.get()
        );

        if (outcome.isEmpty()) {
            logger.warn("Hybrid waterfall found no valid bounds for: {}", inputPath);
            return false;
        }

        HybridAutoDetector.DetectionOutcome hit = outcome.get();
        VolumeAnalyzer.IntroOutroResult res = hit.result();
        logger.info("HybridDetectStrategy trim via {}: {}s - {}s",
                hit.source().badge(), res.recommendedTrimStart, res.recommendedTrimEnd);
        return trimFacade.trimVideo(inputPath, outputPath, res.recommendedTrimStart, res.recommendedTrimEnd);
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
