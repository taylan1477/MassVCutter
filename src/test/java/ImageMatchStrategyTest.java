import io.github.taylan1477.massvideocutter.core.ImageHashMatcher;
import io.github.taylan1477.massvideocutter.core.ImageMatchStrategy;
import io.github.taylan1477.massvideocutter.core.TemplateLearner;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ImageMatchStrategyTest {

    private static BufferedImage createHorizontalGradientFrame(boolean darkToLight) {
        BufferedImage img = new BufferedImage(36, 32, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            for (int x = 0; x < 36; x++) {
                int v = darkToLight ? (x * 7) : (252 - x * 7);
                g.setColor(new Color(v, v, v));
                g.drawLine(x, 0, x, 31);
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    private static BufferedImage createIntroPatternFrame() {
        // Horizontal gradient light->dark (left > right) => all 1s dHash (0xFFFFFFFFFFFFFFFFL)
        return createHorizontalGradientFrame(false);
    }

    private static BufferedImage createOutroPatternFrame() {
        // Upper half light->dark, lower half dark->light => half 1s, half 0s (Hamming distance 32 from intro & filler)
        BufferedImage img = new BufferedImage(36, 32, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            for (int y = 0; y < 32; y++) {
                boolean upper = y < 16;
                for (int x = 0; x < 36; x++) {
                    int v = upper ? (252 - x * 7) : (x * 7);
                    g.setColor(new Color(v, v, v));
                    g.drawLine(x, y, x, y);
                }
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    private static BufferedImage createFillerFrame() {
        // Horizontal dark->light (left < right) => all 0s dHash (0x0L, Hamming distance 64 from intro, 32 from outro)
        return createHorizontalGradientFrame(true);
    }

    @Test
    void detectByReferenceImages_findsIntroAndOutroWithCoarseAndFineSearch() {
        BufferedImage introRef = createIntroPatternFrame();
        BufferedImage outroRef = createOutroPatternFrame();
        BufferedImage filler = createFillerFrame();

        ImageHashMatcher matcher = new ImageHashMatcher((file, timestampSec) -> {
            if (Math.abs(timestampSec - 88.0) <= 2.6) {
                return Optional.of(introRef);
            }
            if (Math.abs(timestampSec - 1322.0) <= 2.6) {
                return Optional.of(outroRef);
            }
            return Optional.of(filler);
        });

        ImageMatchStrategy strategy = new ImageMatchStrategy(
                new TrimFacade(), matcher, new TemplateLearner(), () -> introRef, () -> outroRef);

        Optional<VolumeAnalyzer.IntroOutroResult> detected =
                strategy.detectByReferenceImages(new File("ep1.mkv"), 1416.0, introRef, outroRef);

        assertTrue(detected.isPresent());
        assertTrue(Math.abs(detected.get().recommendedTrimStart - 88.0) <= 3.0);
        assertTrue(Math.abs(detected.get().recommendedTrimEnd - 1322.0) <= 3.0);
    }

    @Test
    void detectByReferenceImages_returnsEmptyWhenNoFramesMatch() {
        BufferedImage introRef = createIntroPatternFrame();
        BufferedImage filler = createFillerFrame();

        ImageHashMatcher matcher = new ImageHashMatcher((file, timestampSec) -> Optional.of(filler));
        ImageMatchStrategy strategy = new ImageMatchStrategy(
                new TrimFacade(), matcher, new TemplateLearner(), () -> introRef, () -> null);

        Optional<VolumeAnalyzer.IntroOutroResult> detected =
                strategy.detectByReferenceImages(new File("ep1.mkv"), 1400.0, introRef, null);

        assertTrue(detected.isEmpty());
    }

    @Test
    void learnAndApplyTemplate_projectsSampleTimingAcrossBatchWithVaryingDurations(@TempDir Path tempDir) {
        File sample = tempDir.resolve("ep1.mkv").toFile();
        File ep2 = tempDir.resolve("ep2.mkv").toFile();
        File ep3 = tempDir.resolve("ep3.mkv").toFile();

        Map<File, Double> durations = Map.of(
                sample, 1416.0,
                ep2, 1430.0,
                ep3, 1400.0
        );

        ImageMatchStrategy strategy = new ImageMatchStrategy(new TrimFacade(), () -> null, () -> null);
        Map<File, VolumeAnalyzer.IntroOutroResult> batch = strategy.learnAndApplyTemplate(
                sample,
                1416.0,
                80.0,
                1320.0,
                List.of(sample, ep2, ep3),
                f -> durations.getOrDefault(f, 0.0)
        );

        assertEquals(3, batch.size());
        assertEquals(80.0, batch.get(ep2).introEnd, 0.01);
        assertEquals(1334.0, batch.get(ep2).outroStart, 0.01);
        assertEquals(82.0, batch.get(ep2).recommendedTrimStart, 0.01);
        assertEquals(1332.0, batch.get(ep2).recommendedTrimEnd, 0.01);

        assertEquals(80.0, batch.get(ep3).introEnd, 0.01);
        assertEquals(1304.0, batch.get(ep3).outroStart, 0.01);
    }

    @Test
    void trim_usesExplicitBoundsOrFallsBackToReferenceMatch() {
        BufferedImage introRef = createIntroPatternFrame();
        BufferedImage filler = createFillerFrame();

        AtomicReference<String> recorded = new AtomicReference<>();
        TrimFacade fakeFacade = new TrimFacade() {
            @Override
            public boolean trimVideo(String inputPath, String outputPath, double startTime, double endTime) {
                recorded.set(String.format(Locale.US, "%s:%.1f-%.1f", outputPath, startTime, endTime));
                return true;
            }
        };

        ImageHashMatcher matcher = new ImageHashMatcher((file, timestampSec) -> {
            if (Math.abs(timestampSec - 85.0) < 0.01) {
                return Optional.of(introRef);
            }
            return Optional.of(filler);
        });

        ImageMatchStrategy strategy = new ImageMatchStrategy(
                fakeFacade, matcher, new TemplateLearner(), () -> introRef, () -> null);

        // Explicit bounds take precedence
        assertTrue(strategy.trim("ep1.mkv", "out1.mkv", 40.0, 1250.0));
        assertEquals("out1.mkv:40.0-1250.0", recorded.get());

        // Auto fallback using fallback duration (1400.0) when video is not on disk
        assertTrue(strategy.trim("ep1.mkv", "out2.mkv", 0.0, 1400.0));
        assertTrue(recorded.get().startsWith("out2.mkv:85.0-1400.0"));
    }
}
