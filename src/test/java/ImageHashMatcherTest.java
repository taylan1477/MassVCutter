import io.github.taylan1477.massvideocutter.core.ImageHashMatcher;
import io.github.taylan1477.massvideocutter.core.TemplateLearner;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ImageHashMatcherTest {

    @Test
    void computeDHashProducesSameHashForIdenticalAndBrightnessShiftedImages() {
        BufferedImage base = createBlockPattern(90, 80, 0, 0);
        BufferedImage copy = createBlockPattern(90, 80, 0, 0);
        BufferedImage brightnessShifted = createBlockPattern(90, 80, 0, 20);

        long baseHash = ImageHashMatcher.computeDHash(base);
        long copyHash = ImageHashMatcher.computeDHash(copy);
        long shiftedHash = ImageHashMatcher.computeDHash(brightnessShifted);

        assertNotEquals(0L, baseHash);
        assertEquals(baseHash, copyHash);
        assertEquals(0, ImageHashMatcher.hammingDistance(baseHash, copyHash));
        assertEquals(1.0, ImageHashMatcher.similarity(baseHash, copyHash), 1e-9);

        assertEquals(baseHash, shiftedHash);
        assertEquals(1.0, ImageHashMatcher.similarity(baseHash, shiftedHash), 1e-9);
    }

    @Test
    void computeDHashDetectsSpatiallyShiftedAndInvertedImages() {
        BufferedImage base = createBlockPattern(90, 80, 0, 0);
        BufferedImage spatiallyShifted = createBlockPattern(90, 80, 2, 0);
        BufferedImage inverted = createGradientPattern(90, 80, 0, true);
        BufferedImage originalGradient = createGradientPattern(90, 80, 0, false);

        long baseHash = ImageHashMatcher.computeDHash(base);
        long shiftedHash = ImageHashMatcher.computeDHash(spatiallyShifted);
        assertTrue(ImageHashMatcher.similarity(baseHash, shiftedHash) >= 0.85,
                "Slightly shifted image should retain high dHash similarity");

        long origGradHash = ImageHashMatcher.computeDHash(originalGradient);
        long invGradHash = ImageHashMatcher.computeDHash(inverted);
        assertEquals(64, ImageHashMatcher.hammingDistance(origGradHash, invGradHash));
        assertEquals(0.0, ImageHashMatcher.similarity(origGradHash, invGradHash), 1e-9);
    }

    @Test
    void hammingDistanceAndSimilarityHandleKnownBitPatterns() {
        assertEquals(0, ImageHashMatcher.hammingDistance(0L, 0L));
        assertEquals(64, ImageHashMatcher.hammingDistance(0L, -1L));
        assertEquals(32, ImageHashMatcher.hammingDistance(0x00000000FFFFFFFFL, 0L));

        assertEquals(1.0, ImageHashMatcher.similarity(0x123456789ABCDEF0L, 0x123456789ABCDEF0L), 1e-9);
        assertEquals(0.5, ImageHashMatcher.similarity(0x00000000FFFFFFFFL, 0L), 1e-9);
        assertEquals(0.0, ImageHashMatcher.similarity(0L, -1L), 1e-9);
    }

    @Test
    void findReferenceTimestampLocatesMatchingFrameViaSupplier() {
        BufferedImage reference = createGradientPattern(90, 80, 0, false);
        BufferedImage decoy = createGradientPattern(90, 80, 0, true);
        File dummyVideo = new File("episode01.mp4");

        ImageHashMatcher matcher = new ImageHashMatcher((file, t) -> {
            assertEquals(dummyVideo, file);
            if (Math.abs(t - 12.0) < 1e-6) {
                return Optional.of(reference);
            }
            return Optional.of(decoy);
        });

        Optional<Double> match = matcher.findReferenceTimestamp(dummyVideo, reference, 0.0, 20.0, 2.0, 0.90);
        assertTrue(match.isPresent());
        assertEquals(12.0, match.get(), 1e-6);

        Optional<Double> noMatch = matcher.findReferenceTimestamp(dummyVideo, reference, 0.0, 10.0, 2.0, 0.90);
        assertTrue(noMatch.isEmpty());
    }

    @Test
    void templateLearnerLearnsAndAppliesToBatch() {
        TemplateLearner learner = new TemplateLearner();
        VolumeAnalyzer.IntroOutroResult sample = new VolumeAnalyzer.IntroOutroResult(
                10.0, 100.0,
                1300.0, 1390.0,
                102.0, 1298.0,
                1440.0
        );

        TemplateLearner.EpisodeTemplate template = learner.learnFromEpisode(1440.0, sample, 0x1111L, 0x2222L);
        assertEquals(10.0, template.introStartOffset(), 1e-6);
        assertEquals(90.0, template.introDuration(), 1e-6);
        assertEquals(140.0, template.outroDistanceFromEnd(), 1e-6);
        assertEquals(90.0, template.outroDuration(), 1e-6);
        assertEquals(0x1111L, template.introFrameHash());
        assertEquals(0x2222L, template.outroFrameHash());

        assertThrows(IllegalArgumentException.class,
                () -> learner.learnFromEpisode(0.0, sample, 0L, 0L));

        File ep2 = new File("ep02.mp4");
        File ep3Short = new File("ep03_short.mp4");
        Map<File, Double> batch = new LinkedHashMap<>();
        batch.put(ep2, 1500.0);
        batch.put(ep3Short, 180.0);

        Map<File, VolumeAnalyzer.IntroOutroResult> results = learner.applyToBatch(template, batch);
        assertEquals(2, results.size());

        VolumeAnalyzer.IntroOutroResult ep2Res = results.get(ep2);
        assertEquals(10.0, ep2Res.introStart, 1e-6);
        assertEquals(100.0, ep2Res.introEnd, 1e-6);
        assertEquals(1360.0, ep2Res.outroStart, 1e-6);
        assertEquals(1450.0, ep2Res.outroEnd, 1e-6);
        assertEquals(102.0, ep2Res.recommendedTrimStart, 1e-6);
        assertEquals(1358.0, ep2Res.recommendedTrimEnd, 1e-6);
        assertEquals(1500.0, ep2Res.videoDuration, 1e-6);

        // Short video: outro clamped after intro, no inverted bounds
        VolumeAnalyzer.IntroOutroResult ep3Res = results.get(ep3Short);
        assertEquals(10.0, ep3Res.introStart, 1e-6);
        assertEquals(100.0, ep3Res.introEnd, 1e-6);
        assertEquals(100.0, ep3Res.outroStart, 1e-6);
        assertEquals(180.0, ep3Res.outroEnd, 1e-6);
        assertTrue(ep3Res.recommendedTrimStart <= ep3Res.recommendedTrimEnd);
        assertTrue(ep3Res.recommendedTrimEnd <= 180.0);
    }

    private static BufferedImage createGradientPattern(int width, int height, int brightnessOffset, boolean inverted) {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int base = (int) Math.round((x * 200.0) / Math.max(1, width - 1)) + 20;
                int lum = Math.max(0, Math.min(255, (inverted ? 255 - base : base) + brightnessOffset));
                img.setRGB(x, y, new Color(lum, lum, lum).getRGB());
            }
        }
        return img;
    }

    private static BufferedImage createBlockPattern(int width, int height, int shiftX, int brightnessOffset) {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int sx = x + shiftX;
                boolean bright = ((sx / 20) + (y / 20)) % 2 == 0;
                int base = bright ? 220 : 35;
                int lum = Math.max(0, Math.min(255, base + brightnessOffset));
                img.setRGB(x, y, new Color(lum, lum, lum).getRGB());
            }
        }
        return img;
    }
}
