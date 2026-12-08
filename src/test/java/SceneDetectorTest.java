import io.github.taylan1477.massvideocutter.core.SceneDetectStrategy;
import io.github.taylan1477.massvideocutter.core.SceneDetector;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SceneDetectorTest {

    @Test
    void parseShowInfoTimestampsExtractsPtsTimeValues() {
        String ffmpegOutput = """
                ffmpeg version 7.1.1-essentials_build
                Input #0, matroska,webm, from 'episode.mkv':
                [Parsed_showinfo_1 @ 000001a2b3c4d5e0] n:   0 pts:  12012 pts_time:12.012   duration:   41708 duration_time:0.0417083 fmt:yuv420p
                [Parsed_showinfo_1 @ 000001a2b3c4d5e0] n:   1 pts:  18500 pts_time:18.5     pos:   456789 type:I
                [Parsed_showinfo_1 @ 000001a2b3c4d5e0] n:   2 pts:  89250 pts_time:89.25   pos:  1234567 type:I
                frame=  500 fps=240 q=-0.0 Lsize=N/A time=00:24:00.00 bitrate=N/A
                [Parsed_showinfo_1 @ 000001a2b3c4d5e0] n:   3 pts:1320000 pts_time:1.32e+03 pos: 9876543 type:P
                """;

        List<Double> timestamps = SceneDetector.parseShowInfoTimestamps(ffmpegOutput);

        assertEquals(List.of(12.012, 18.5, 89.25, 1320.0), timestamps);
    }

    @Test
    void parseShowInfoTimestampsHandlesEmptyAndInvalidInputs() {
        assertTrue(SceneDetector.parseShowInfoTimestamps(null).isEmpty());
        assertTrue(SceneDetector.parseShowInfoTimestamps("   ").isEmpty());
        assertTrue(SceneDetector.parseShowInfoTimestamps("[Parsed_showinfo_1 @ 0x0] pts_time:N/A").isEmpty());
        assertTrue(SceneDetector.parseShowInfoTimestamps("[Parsed_showinfo_1 @ 0x0] pts_time:-5.0").isEmpty());
    }

    @Test
    void inferIntroOutroDetectsBothIntroAndOutroClusters() {
        List<Double> scenes = List.of(
                4.0, 9.0, 15.0, 22.0, 30.0, 38.0, 47.0, 56.0, 66.0, 77.0, 88.0,
                145.0, 290.0, 520.0, 810.0, 1100.0, 1240.0,
                1315.0, 1321.0, 1328.0, 1336.0, 1345.0, 1355.0, 1366.0, 1378.0, 1390.0,
                1432.0
        );

        VolumeAnalyzer.IntroOutroResult result = SceneDetector.inferIntroOutro(scenes, 1440.0);

        assertNotNull(result);
        assertEquals(4.0, result.introStart, 0.001);
        assertEquals(88.0, result.introEnd, 0.001);
        assertEquals(1315.0, result.outroStart, 0.001);
        assertEquals(1390.0, result.outroEnd, 0.001);
        assertEquals(88.0, result.recommendedTrimStart, 0.001);
        assertEquals(1315.0, result.recommendedTrimEnd, 0.001);
        assertEquals(1440.0, result.videoDuration, 0.001);
    }

    @Test
    void inferIntroOutroPrefersActualIntroAfterColdOpen() {
        List<Double> scenes = List.of(
                6.0, 12.0, 18.0,
                55.0, 60.0, 66.0, 72.0, 79.0, 86.0, 94.0, 102.0, 111.0, 120.0, 130.0, 142.0,
                210.0, 480.0, 900.0
        );

        VolumeAnalyzer.IntroOutroResult result = SceneDetector.inferIntroOutro(scenes, 1440.0);

        assertNotNull(result);
        assertEquals(55.0, result.introStart, 0.001);
        assertEquals(142.0, result.introEnd, 0.001);
        assertEquals(-1.0, result.outroStart, 0.001);
        assertEquals(142.0, result.recommendedTrimStart, 0.001);
        assertEquals(1440.0, result.recommendedTrimEnd, 0.001);
    }

    @Test
    void inferIntroOutroReturnsFullSpanWhenNoClustersFound() {
        List<Double> sparseScenes = List.of(35.0, 95.0, 210.0, 560.0, 1020.0, 1360.0);

        VolumeAnalyzer.IntroOutroResult result = SceneDetector.inferIntroOutro(sparseScenes, 1440.0);

        assertNotNull(result);
        assertEquals(-1.0, result.introStart, 0.001);
        assertEquals(-1.0, result.introEnd, 0.001);
        assertEquals(-1.0, result.outroStart, 0.001);
        assertEquals(-1.0, result.outroEnd, 0.001);
        assertEquals(0.0, result.recommendedTrimStart, 0.001);
        assertEquals(1440.0, result.recommendedTrimEnd, 0.001);
        assertNull(SceneDetector.inferIntroOutro(sparseScenes, 0.0));
    }

    @Test
    void strategyDelegatesExplicitBoundsWithoutRunningDetector() {
        RecordingTrimFacade facade = new RecordingTrimFacade(true);
        AtomicBoolean detectorCalled = new AtomicBoolean(false);
        SceneDetector stubDetector = new SceneDetector() {
            @Override
            public VolumeAnalyzer.IntroOutroResult detectIntroOutro(String videoPath) {
                detectorCalled.set(true);
                return null;
            }
        };

        SceneDetectStrategy strategy = new SceneDetectStrategy(facade, stubDetector);
        boolean success = strategy.trim("in.mp4", "out.mp4", 42.0, 1280.0);

        assertTrue(success);
        assertFalse(detectorCalled.get());
        assertEquals(42.0, facade.lastStart.get(), 0.001);
        assertEquals(1280.0, facade.lastEnd.get(), 0.001);
    }

    @Test
    void strategyUsesDetectedBoundsInAutoMode() {
        RecordingTrimFacade facade = new RecordingTrimFacade(true);
        SceneDetector stubDetector = new SceneDetector() {
            @Override
            public VolumeAnalyzer.IntroOutroResult detectIntroOutro(String videoPath) {
                return new VolumeAnalyzer.IntroOutroResult(5.0, 90.0, 1300.0, 1390.0, 90.0, 1300.0, 1440.0);
            }
        };

        SceneDetectStrategy strategy = new SceneDetectStrategy(facade, stubDetector);
        boolean success = strategy.trim("in.mp4", "out.mp4", 0.0, 0.0);

        assertTrue(success);
        assertTrue(facade.called.get());
        assertEquals(90.0, facade.lastStart.get(), 0.001);
        assertEquals(1300.0, facade.lastEnd.get(), 0.001);
    }

    @Test
    void strategyReturnsFalseOnNullOrInvalidDetection() {
        RecordingTrimFacade facade = new RecordingTrimFacade(true);

        SceneDetector nullDetector = new SceneDetector() {
            @Override
            public VolumeAnalyzer.IntroOutroResult detectIntroOutro(String videoPath) {
                return null;
            }
        };
        assertFalse(new SceneDetectStrategy(facade, nullDetector).trim("in.mp4", "out.mp4", 0.0, 0.0));
        assertFalse(facade.called.get());

        SceneDetector invalidBoundsDetector = new SceneDetector() {
            @Override
            public VolumeAnalyzer.IntroOutroResult detectIntroOutro(String videoPath) {
                return new VolumeAnalyzer.IntroOutroResult(10.0, 200.0, 150.0, 220.0, 200.0, 150.0, 1440.0);
            }
        };
        assertFalse(new SceneDetectStrategy(facade, invalidBoundsDetector).trim("in.mp4", "out.mp4", 0.0, 0.0));
        assertFalse(facade.called.get());
    }

    private static final class RecordingTrimFacade extends TrimFacade {
        private final boolean returnValue;
        final AtomicBoolean called = new AtomicBoolean(false);
        final AtomicReference<Double> lastStart = new AtomicReference<>();
        final AtomicReference<Double> lastEnd = new AtomicReference<>();

        RecordingTrimFacade(boolean returnValue) {
            this.returnValue = returnValue;
        }

        @Override
        public boolean trimVideo(String inputPath, String outputPath, double startSeconds, double endSeconds) {
            called.set(true);
            lastStart.set(startSeconds);
            lastEnd.set(endSeconds);
            return returnValue;
        }
    }
}
