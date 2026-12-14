import io.github.taylan1477.massvideocutter.core.HybridAutoDetector;
import io.github.taylan1477.massvideocutter.core.HybridAutoDetector.DetectionOutcome;
import io.github.taylan1477.massvideocutter.core.HybridAutoDetector.DetectionSource;
import io.github.taylan1477.massvideocutter.core.HybridAutoDetector.StageDetector;
import io.github.taylan1477.massvideocutter.core.HybridDetectStrategy;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class HybridAutoDetectorTest {

    @Test
    void detect_shortCircuitsOnChapterHitWithoutCallingLaterStages() {
        AtomicInteger laterCalls = new AtomicInteger(0);
        Map<DetectionSource, StageDetector> stages = new EnumMap<>(DetectionSource.class);
        stages.put(DetectionSource.CHAPTER, (f, d, s, i, o) ->
                Optional.of(new VolumeAnalyzer.IntroOutroResult(0, 80, 1320, 1400, 80, 1320, 1416)));
        for (DetectionSource src : DetectionSource.values()) {
            if (src != DetectionSource.CHAPTER) {
                stages.put(src, (f, d, s, i, o) -> {
                    laterCalls.incrementAndGet();
                    return Optional.empty();
                });
            }
        }

        HybridAutoDetector detector = new HybridAutoDetector(stages);
        DetectionOutcome outcome = detector.detect(
                new File("Hunter x Hunter - S01E001.mkv"), 1416.0, null, null, null).orElseThrow();

        assertEquals(DetectionSource.CHAPTER, outcome.source());
        assertEquals("[Chapter]", outcome.source().badge());
        assertEquals(80.0, outcome.result().recommendedTrimStart, 0.01);
        assertEquals(0, laterCalls.get());
    }

    @Test
    void detect_degradesGracefullyWhenOnlineStageThrowsAndFallsBackToSubtitle() {
        Map<DetectionSource, StageDetector> stages = new EnumMap<>(DetectionSource.class);
        stages.put(DetectionSource.CHAPTER, (f, d, s, i, o) -> Optional.empty());
        stages.put(DetectionSource.TRIMDB, (f, d, s, i, o) -> {
            throw new IOException("Connection refused");
        });
        stages.put(DetectionSource.ANISKIP, (f, d, s, i, o) -> {
            throw new IOException("Offline");
        });
        stages.put(DetectionSource.SUBTITLE, (f, d, s, i, o) ->
                Optional.of(new VolumeAnalyzer.IntroOutroResult(5, 95, 1310, 1400, 95, 1310, 1420)));
        stages.put(DetectionSource.AUDIO, (f, d, s, i, o) ->
                Optional.of(new VolumeAnalyzer.IntroOutroResult(0, 60, 0, 0, 60, 1420, 1420)));

        HybridAutoDetector detector = new HybridAutoDetector(stages);
        DetectionOutcome outcome = detector.detect(new File("ep2.mkv"), 1420.0, "MyShow", null, null).orElseThrow();

        assertEquals(DetectionSource.SUBTITLE, outcome.source());
        assertEquals("[Sub]", outcome.source().badge());
        assertEquals(95.0, outcome.result().recommendedTrimStart, 0.01);
    }

    @Test
    void detect_fallsThroughEntireWaterfallInExactPriorityOrderToScene() {
        List<DetectionSource> visited = new ArrayList<>();
        Map<DetectionSource, StageDetector> stages = new EnumMap<>(DetectionSource.class);
        for (DetectionSource src : DetectionSource.values()) {
            stages.put(src, (f, d, s, i, o) -> {
                visited.add(src);
                if (src == DetectionSource.SCENE) {
                    return Optional.of(new VolumeAnalyzer.IntroOutroResult(0, 90, 1300, 1400, 90, 1300, 1410));
                }
                return Optional.empty();
            });
        }

        HybridAutoDetector detector = new HybridAutoDetector(stages);
        DetectionOutcome outcome = detector.detect(new File("ep3.mkv"), 1410.0, null, null, null).orElseThrow();

        assertEquals(DetectionSource.SCENE, outcome.source());
        assertEquals(List.of(DetectionSource.values()), visited);
    }

    @Test
    void detect_returnsEmptyWhenAllStagesMissOrReturnInvalidBounds() {
        Map<DetectionSource, StageDetector> stages = new EnumMap<>(DetectionSource.class);
        stages.put(DetectionSource.CHAPTER, (f, d, s, i, o) ->
                Optional.of(new VolumeAnalyzer.IntroOutroResult(0, 200, 150, 250, 200, 150, 300)));
        stages.put(DetectionSource.AUDIO, (f, d, s, i, o) -> Optional.empty());

        HybridAutoDetector detector = new HybridAutoDetector(stages);
        assertTrue(detector.detect(new File("ep4.mkv"), 300.0, null, null, null).isEmpty());
    }

    @Test
    void hybridDetectStrategy_usesExplicitBoundsOrFallsBackToWaterfall() {
        AtomicReference<String> recorded = new AtomicReference<>();
        TrimFacade fakeFacade = new TrimFacade() {
            @Override
            public boolean trimVideo(String inputPath, String outputPath, double startTime, double endTime) {
                recorded.set(String.format(Locale.US, "%s:%.1f-%.1f", outputPath, startTime, endTime));
                return true;
            }
        };

        Map<DetectionSource, StageDetector> stages = Map.of(
                DetectionSource.ANISKIP, (f, d, s, i, o) ->
                        Optional.of(new VolumeAnalyzer.IntroOutroResult(0, 81.1, 1266.3, 1343.2, 81.1, 1266.3, 1416.0))
        );
        HybridDetectStrategy strategy = new HybridDetectStrategy(
                fakeFacade, new HybridAutoDetector(stages), () -> null, () -> null);

        assertTrue(strategy.trim("ep1.mkv", "explicit.mkv", 30.0, 1200.0));
        assertEquals("explicit.mkv:30.0-1200.0", recorded.get());

        assertTrue(strategy.trim("ep1.mkv", "auto.mkv", 0.0, 1416.0));
        assertEquals("auto.mkv:81.1-1266.3", recorded.get());
    }
}
