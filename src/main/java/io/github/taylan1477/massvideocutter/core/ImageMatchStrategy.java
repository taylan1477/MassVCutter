package io.github.taylan1477.massvideocutter.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Trim strategy powered by {@link ImageHashMatcher} reference-frame matching and
 * {@link TemplateLearner} multi-episode timing projection.
 */
public class ImageMatchStrategy implements TrimStrategy {

    private static final Logger logger = LoggerFactory.getLogger(ImageMatchStrategy.class);

    public static final double DEFAULT_SEARCH_WINDOW_SEC = 300.0;
    public static final double DEFAULT_SEARCH_RATIO = 0.35;
    public static final double COARSE_STEP_SEC = 5.0;
    public static final double FINE_STEP_SEC = 1.0;
    public static final double FINE_RADIUS_SEC = 4.0;
    public static final double DEFAULT_MIN_SIMILARITY = 0.80;

    private final TrimFacade trimFacade;
    private final ImageHashMatcher matcher;
    private final TemplateLearner templateLearner;
    private final Supplier<BufferedImage> introRefSupplier;
    private final Supplier<BufferedImage> outroRefSupplier;

    public ImageMatchStrategy(
            TrimFacade trimFacade,
            Supplier<BufferedImage> introRefSupplier,
            Supplier<BufferedImage> outroRefSupplier) {
        this(trimFacade, new ImageHashMatcher(), new TemplateLearner(), introRefSupplier, outroRefSupplier);
    }

    public ImageMatchStrategy(
            TrimFacade trimFacade,
            ImageHashMatcher matcher,
            TemplateLearner templateLearner,
            Supplier<BufferedImage> introRefSupplier,
            Supplier<BufferedImage> outroRefSupplier) {
        this.trimFacade = Objects.requireNonNull(trimFacade, "trimFacade must not be null");
        this.matcher = Objects.requireNonNull(matcher, "matcher must not be null");
        this.templateLearner = Objects.requireNonNull(templateLearner, "templateLearner must not be null");
        this.introRefSupplier = introRefSupplier != null ? introRefSupplier : () -> null;
        this.outroRefSupplier = outroRefSupplier != null ? outroRefSupplier : () -> null;
    }

    public Optional<VolumeAnalyzer.IntroOutroResult> detectByReferenceImages(
            File videoFile,
            double videoDuration,
            BufferedImage introRef,
            BufferedImage outroRef) {
        if (videoFile == null || !Double.isFinite(videoDuration) || videoDuration <= 0.0) {
            return Optional.empty();
        }
        if (introRef == null && outroRef == null) {
            return Optional.empty();
        }

        double windowSec = Math.min(DEFAULT_SEARCH_WINDOW_SEC, videoDuration * DEFAULT_SEARCH_RATIO);

        Optional<Double> introHit = Optional.empty();
        if (introRef != null && windowSec > 0.0) {
            Optional<Double> coarseIntro = matcher.findReferenceTimestamp(
                    videoFile, introRef, 0.0, windowSec, COARSE_STEP_SEC, DEFAULT_MIN_SIMILARITY);
            if (coarseIntro.isPresent()) {
                double fineStart = Math.max(0.0, coarseIntro.get() - FINE_RADIUS_SEC);
                double fineEnd = Math.min(videoDuration, coarseIntro.get() + FINE_RADIUS_SEC);
                introHit = matcher.findReferenceTimestamp(
                        videoFile, introRef, fineStart, fineEnd, FINE_STEP_SEC, DEFAULT_MIN_SIMILARITY)
                        .or(() -> coarseIntro);
            }
        }

        Optional<Double> outroHit = Optional.empty();
        if (outroRef != null && windowSec > 0.0) {
            double outroSearchStart = Math.max(0.0, videoDuration - windowSec);
            Optional<Double> coarseOutro = matcher.findReferenceTimestamp(
                    videoFile, outroRef, outroSearchStart, videoDuration, COARSE_STEP_SEC, DEFAULT_MIN_SIMILARITY);
            if (coarseOutro.isPresent()) {
                double fineStart = Math.max(0.0, coarseOutro.get() - FINE_RADIUS_SEC);
                double fineEnd = Math.min(videoDuration, coarseOutro.get() + FINE_RADIUS_SEC);
                outroHit = matcher.findReferenceTimestamp(
                        videoFile, outroRef, fineStart, fineEnd, FINE_STEP_SEC, DEFAULT_MIN_SIMILARITY)
                        .or(() -> coarseOutro);
            }
        }

        if (introHit.isEmpty() && outroHit.isEmpty()) {
            return Optional.empty();
        }

        double introEnd = introHit.orElse(0.0);
        double outroStart = outroHit.orElse(0.0);
        double trimStart = introEnd;
        double trimEnd = outroStart > 0.0 ? outroStart : videoDuration;

        if (trimEnd <= trimStart) {
            return Optional.empty();
        }

        return Optional.of(new VolumeAnalyzer.IntroOutroResult(
                0.0,
                introEnd,
                outroStart,
                outroStart > 0.0 ? videoDuration : 0.0,
                trimStart,
                trimEnd,
                videoDuration
        ));
    }

    public Map<File, VolumeAnalyzer.IntroOutroResult> learnAndApplyTemplate(
            File sampleFile,
            double sampleDuration,
            double sampleStart,
            double sampleEnd,
            List<File> targetFiles,
            Function<File, Double> durationProvider) {
        if (sampleFile == null || !Double.isFinite(sampleDuration) || sampleDuration <= 0.0) {
            throw new IllegalArgumentException("sampleFile and positive sampleDuration are required");
        }
        if (targetFiles == null || durationProvider == null) {
            throw new IllegalArgumentException("targetFiles and durationProvider must not be null");
        }

        double introStart = sampleStart > 0.0 ? 0.0 : -1.0;
        double introEnd = sampleStart > 0.0 ? Math.min(sampleStart, sampleDuration) : -1.0;
        double outroStart = (sampleEnd > 0.0 && sampleEnd < sampleDuration) ? sampleEnd : -1.0;
        double outroEnd = outroStart >= 0.0 ? sampleDuration : -1.0;

        VolumeAnalyzer.IntroOutroResult sampleResult = new VolumeAnalyzer.IntroOutroResult(
                introStart, introEnd, outroStart, outroEnd,
                Math.max(0.0, sampleStart),
                sampleEnd > 0.0 ? Math.min(sampleEnd, sampleDuration) : sampleDuration,
                sampleDuration
        );

        long introHash = introEnd > 0.0
                ? ImageHashMatcher.extractFrameWithFfmpeg(sampleFile, Math.max(0.0, introEnd - 1.0))
                        .map(ImageHashMatcher::computeDHash)
                        .orElse(0L)
                : 0L;
        long outroHash = outroStart > 0.0
                ? ImageHashMatcher.extractFrameWithFfmpeg(sampleFile, Math.min(sampleDuration, outroStart + 1.0))
                        .map(ImageHashMatcher::computeDHash)
                        .orElse(0L)
                : 0L;

        TemplateLearner.EpisodeTemplate template =
                templateLearner.learnFromEpisode(sampleDuration, sampleResult, introHash, outroHash);

        Map<File, Double> fileDurations = new LinkedHashMap<>();
        for (File target : targetFiles) {
            if (target == null) {
                continue;
            }
            Double d = durationProvider.apply(target);
            double resolved = (d != null && Double.isFinite(d) && d > 0.0)
                    ? d
                    : (target.equals(sampleFile) ? sampleDuration : -1.0);
            if (resolved > 0.0) {
                fileDurations.put(target, resolved);
            }
        }

        return templateLearner.applyToBatch(template, fileDurations);
    }

    @Override
    public boolean trim(String inputPath, String outputPath, double startTime, double endTime) {
        if (inputPath == null || inputPath.isBlank() || outputPath == null || outputPath.isBlank()) {
            logger.error("Input or output path cannot be null or blank");
            return false;
        }

        if (endTime > startTime && startTime > 0) {
            logger.info("ImageMatchStrategy using explicit bounds: {}s - {}s", startTime, endTime);
            return trimFacade.trimVideo(inputPath, outputPath, startTime, endTime);
        }

        double duration = resolveVideoDuration(inputPath, endTime);
        BufferedImage introRef = introRefSupplier.get();
        BufferedImage outroRef = outroRefSupplier.get();
        Optional<VolumeAnalyzer.IntroOutroResult> detected =
                detectByReferenceImages(new File(inputPath), duration, introRef, outroRef);

        if (detected.isEmpty()) {
            logger.warn("No reference-image match found for: {}", inputPath);
            return false;
        }

        VolumeAnalyzer.IntroOutroResult res = detected.get();
        logger.info("ImageMatchStrategy trim: {}s - {}s", res.recommendedTrimStart, res.recommendedTrimEnd);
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
