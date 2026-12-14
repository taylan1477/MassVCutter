package io.github.taylan1477.massvideocutter.core;

import io.github.taylan1477.massvideocutter.core.metadata.AniSkipClient;
import io.github.taylan1477.massvideocutter.core.trimdb.EpisodeMatcher;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Smart hybrid auto-detection waterfall orchestrating detectors from fastest/most accurate
 * to signal-based heuristics:
 * Chapter -> TrimDB -> AniSkip -> Subtitle -> Image Template -> Audio -> Scene.
 */
public class HybridAutoDetector {

    private static final Logger logger = LoggerFactory.getLogger(HybridAutoDetector.class);

    public enum DetectionSource {
        CHAPTER("[Chapter]"),
        TRIMDB("[TrimDB]"),
        ANISKIP("[AniSkip]"),
        SUBTITLE("[Sub]"),
        IMAGE_TEMPLATE("[Image]"),
        AUDIO("[Audio]"),
        SCENE("[Scene]");

        private final String badge;

        DetectionSource(String badge) {
            this.badge = badge;
        }

        public String badge() {
            return badge;
        }
    }

    public record DetectionOutcome(DetectionSource source, VolumeAnalyzer.IntroOutroResult result) {}

    @FunctionalInterface
    public interface StageDetector {
        Optional<VolumeAnalyzer.IntroOutroResult> detect(
                File videoFile,
                double videoDuration,
                String seriesName,
                BufferedImage introRef,
                BufferedImage outroRef) throws Exception;
    }

    private final Map<DetectionSource, StageDetector> stages;

    public HybridAutoDetector() {
        this(
                new ChapterDetector(),
                new TrimDbApiClient(),
                new AniSkipClient(),
                new SubtitleDetector(),
                new ImageMatchStrategy(new TrimFacade(), () -> null, () -> null),
                new VolumeAnalyzer(),
                new SceneDetector()
        );
    }

    public HybridAutoDetector(
            ChapterDetector chapterDetector,
            TrimDbApiClient trimDbClient,
            AniSkipClient aniSkipClient,
            SubtitleDetector subtitleDetector,
            ImageMatchStrategy imageMatchStrategy,
            VolumeAnalyzer volumeAnalyzer,
            SceneDetector sceneDetector) {
        Objects.requireNonNull(chapterDetector, "chapterDetector must not be null");
        Objects.requireNonNull(trimDbClient, "trimDbClient must not be null");
        Objects.requireNonNull(aniSkipClient, "aniSkipClient must not be null");
        Objects.requireNonNull(subtitleDetector, "subtitleDetector must not be null");
        Objects.requireNonNull(imageMatchStrategy, "imageMatchStrategy must not be null");
        Objects.requireNonNull(volumeAnalyzer, "volumeAnalyzer must not be null");
        Objects.requireNonNull(sceneDetector, "sceneDetector must not be null");

        AtomicBoolean trimDbOffline = new AtomicBoolean(false);
        ConcurrentHashMap<String, List<TrimRecipe>> trimDbCache = new ConcurrentHashMap<>();
        EpisodeMatcher episodeMatcher = new EpisodeMatcher();

        Map<DetectionSource, StageDetector> defaultStages = new LinkedHashMap<>();
        defaultStages.put(DetectionSource.CHAPTER,
                (file, duration, series, introRef, outroRef) ->
                        chapterDetector.detectIntroOutro(file, duration));

        defaultStages.put(DetectionSource.TRIMDB,
                (file, duration, series, introRef, outroRef) ->
                        detectFromTrimDb(trimDbClient, trimDbOffline, trimDbCache, episodeMatcher, file, duration, series));

        defaultStages.put(DetectionSource.ANISKIP,
                (file, duration, series, introRef, outroRef) -> {
                    if (series == null || series.isBlank()) {
                        return Optional.empty();
                    }
                    int ep = EpisodeMatcher.extractEpisodeNumber(file.getName(), series);
                    if (ep <= 0) {
                        return Optional.empty();
                    }
                    return aniSkipClient.detectEpisode(series, ep, duration);
                });

        defaultStages.put(DetectionSource.SUBTITLE,
                (file, duration, series, introRef, outroRef) ->
                        subtitleDetector.detectIntroOutro(file, duration));

        defaultStages.put(DetectionSource.IMAGE_TEMPLATE,
                (file, duration, series, introRef, outroRef) -> {
                    if (introRef == null && outroRef == null) {
                        return Optional.empty();
                    }
                    return imageMatchStrategy.detectByReferenceImages(file, duration, introRef, outroRef);
                });

        defaultStages.put(DetectionSource.AUDIO,
                (file, duration, series, introRef, outroRef) ->
                        Optional.ofNullable(volumeAnalyzer.detectIntroOutro(file.getAbsolutePath())));

        defaultStages.put(DetectionSource.SCENE,
                (file, duration, series, introRef, outroRef) ->
                        Optional.ofNullable(sceneDetector.detectIntroOutro(file.getAbsolutePath())));

        this.stages = Collections.unmodifiableMap(defaultStages);
    }

    public HybridAutoDetector(Map<DetectionSource, StageDetector> customStages) {
        if (customStages == null || customStages.isEmpty()) {
            throw new IllegalArgumentException("customStages must not be empty");
        }
        Map<DetectionSource, StageDetector> ordered = new LinkedHashMap<>();
        for (DetectionSource source : DetectionSource.values()) {
            if (customStages.containsKey(source) && customStages.get(source) != null) {
                ordered.put(source, customStages.get(source));
            }
        }
        this.stages = Collections.unmodifiableMap(ordered);
    }

    public Optional<DetectionOutcome> detect(
            File videoFile,
            double videoDuration,
            String seriesHint,
            BufferedImage introRef,
            BufferedImage outroRef) {
        if (videoFile == null) {
            return Optional.empty();
        }

        String seriesName = (seriesHint != null && !seriesHint.isBlank())
                ? seriesHint.trim()
                : AniSkipClient.inferSeriesNameFromFilename(videoFile.getName());

        for (Map.Entry<DetectionSource, StageDetector> entry : stages.entrySet()) {
            DetectionSource source = entry.getKey();
            StageDetector detector = entry.getValue();
            try {
                Optional<VolumeAnalyzer.IntroOutroResult> candidate =
                        detector.detect(videoFile, videoDuration, seriesName, introRef, outroRef);
                if (candidate != null && candidate.isPresent()) {
                    VolumeAnalyzer.IntroOutroResult res = candidate.get();
                    if (res != null && res.recommendedTrimEnd > res.recommendedTrimStart) {
                        logger.info("Waterfall matched {} via {}", videoFile.getName(), source.badge());
                        return Optional.of(new DetectionOutcome(source, res));
                    }
                }
            } catch (Exception e) {
                logger.debug("Waterfall stage {} skipped for {}: {}",
                        source.badge(), videoFile.getName(), e.getMessage());
            }
        }
        return Optional.empty();
    }

    private static Optional<VolumeAnalyzer.IntroOutroResult> detectFromTrimDb(
            TrimDbApiClient client,
            AtomicBoolean offlineFlag,
            ConcurrentHashMap<String, List<TrimRecipe>> cache,
            EpisodeMatcher matcher,
            File file,
            double duration,
            String series) {
        if (offlineFlag.get() || series == null || series.isBlank()) {
            return Optional.empty();
        }
        String cacheKey = series.toLowerCase(Locale.ROOT);
        List<TrimRecipe> recipes = cache.get(cacheKey);
        if (recipes == null) {
            try {
                recipes = client.searchRecipes(series);
                cache.put(cacheKey, recipes != null ? recipes : List.of());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } catch (IOException e) {
                offlineFlag.set(true);
                logger.debug("TrimDB unreachable during waterfall; skipping remaining TrimDB checks: {}", e.getMessage());
                return Optional.empty();
            } catch (Exception e) {
                return Optional.empty();
            }
        }
        if (recipes == null || recipes.isEmpty()) {
            return Optional.empty();
        }

        for (TrimRecipe recipe : recipes) {
            if (recipe == null || recipe.getEpisodes() == null || recipe.getEpisodes().isEmpty()) {
                continue;
            }
            Optional<EpisodeTrim> matched = matcher.match(file, duration, recipe.getEpisodes(), recipe.getSeries());
            if (matched.isPresent()) {
                Optional<VolumeAnalyzer.IntroOutroResult> converted = toIntroOutroResult(matched.get(), duration);
                if (converted.isPresent()) {
                    return converted;
                }
            }
        }
        return Optional.empty();
    }

    static Optional<VolumeAnalyzer.IntroOutroResult> toIntroOutroResult(EpisodeTrim ep, double fallbackDuration) {
        if (ep == null) {
            return Optional.empty();
        }
        double totalDuration = fallbackDuration > 0.0
                ? fallbackDuration
                : (ep.getDuration() != null && ep.getDuration() > 0.0 ? ep.getDuration() : 0.0);
        double introStart = ep.getIntroStart() != null ? ep.getIntroStart() : 0.0;
        double introEnd = ep.getIntroEnd() != null ? ep.getIntroEnd() : 0.0;
        double outroStart = ep.getOutroStart() != null ? ep.getOutroStart() : 0.0;
        double outroEnd = ep.getOutroEnd() != null ? ep.getOutroEnd() : 0.0;

        if (totalDuration <= 0.0) {
            totalDuration = Math.max(outroEnd, introEnd);
        }
        if (totalDuration <= 0.0) {
            return Optional.empty();
        }

        double trimStart = introEnd > 0.0 ? introEnd : 0.0;
        double trimEnd = outroStart > 0.0 ? Math.min(outroStart, totalDuration) : totalDuration;
        if (trimEnd <= trimStart) {
            return Optional.empty();
        }

        return Optional.of(new VolumeAnalyzer.IntroOutroResult(
                introStart, introEnd, outroStart, outroEnd, trimStart, trimEnd, totalDuration
        ));
    }
}
