import io.github.taylan1477.massvideocutter.core.ChapterDetectStrategy;
import io.github.taylan1477.massvideocutter.core.ChapterDetector;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ChapterDetectorTest {

    @Test
    void buildProbeChaptersCommand_includesShowChaptersAndJsonFormat() {
        List<String> cmd = ChapterDetector.buildProbeChaptersCommand("ffprobe", "episode01.mkv");

        assertEquals("ffprobe", cmd.get(0));
        assertTrue(cmd.contains("-show_chapters"));
        assertTrue(cmd.contains("-of") && "json".equals(cmd.get(cmd.indexOf("-of") + 1)));
        assertEquals("episode01.mkv", cmd.get(cmd.size() - 1));
    }

    @Test
    void parseChaptersJson_detectsAnimeOpEdAndPreviewChapters() {
        String json = """
                {
                  "format": { "duration": "1440.0" },
                  "chapters": [
                    { "start_time": "0.0", "end_time": "60.0", "tags": { "title": "Prologue" } },
                    { "start_time": "60.0", "end_time": "150.0", "tags": { "title": "OP - Inner Universe" } },
                    { "start_time": "150.0", "end_time": "750.0", "tags": { "title": "Part A" } },
                    { "start_time": "750.0", "end_time": "1320.0", "tags": { "title": "Part B" } },
                    { "start_time": "1320.0", "end_time": "1410.0", "tags": { "title": "ED" } },
                    { "start_time": "1410.0", "end_time": "1440.0", "tags": { "title": "Next Episode Preview" } }
                  ]
                }
                """;

        ChapterDetector detector = new ChapterDetector("ffprobe");
        Optional<VolumeAnalyzer.IntroOutroResult> result = detector.parseChaptersJson(json, 0.0);

        assertTrue(result.isPresent());
        VolumeAnalyzer.IntroOutroResult r = result.get();
        assertEquals(60.0, r.introStart, 0.01);
        assertEquals(150.0, r.introEnd, 0.01);
        assertEquals(1320.0, r.outroStart, 0.01);
        assertEquals(1440.0, r.outroEnd, 0.01);
        assertEquals(150.0, r.recommendedTrimStart, 0.01);
        assertEquals(1320.0, r.recommendedTrimEnd, 0.01);
        assertEquals(1440.0, r.videoDuration, 0.01);
    }

    @Test
    void parseChaptersJson_detectsIntroOnlyAndOutroOnly() {
        String introOnlyJson = """
                {
                  "format": { "duration": "1400.0" },
                  "chapters": [
                    { "start_time": "0.0", "end_time": "90.0", "tags": { "title": "Opening" } },
                    { "start_time": "90.0", "end_time": "1400.0", "tags": { "title": "Main Episode" } }
                  ]
                }
                """;

        ChapterDetector detector = new ChapterDetector("ffprobe");
        VolumeAnalyzer.IntroOutroResult introOnly = detector.parseChaptersJson(introOnlyJson, 0.0).orElseThrow();
        assertEquals(90.0, introOnly.recommendedTrimStart, 0.01);
        assertEquals(1400.0, introOnly.recommendedTrimEnd, 0.01);
        assertEquals(0.0, introOnly.outroStart, 0.01);

        String outroOnlyJson = """
                {
                  "chapters": [
                    { "start_time": "0.0", "end_time": "1310.0", "tags": { "title": "Episode" } },
                    { "start_time": "1310.0", "end_time": "1400.0", "tags": { "title": "Ending Credits" } }
                  ]
                }
                """;
        VolumeAnalyzer.IntroOutroResult outroOnly = detector.parseChaptersJson(outroOnlyJson, 1400.0).orElseThrow();
        assertEquals(0.0, outroOnly.recommendedTrimStart, 0.01);
        assertEquals(1310.0, outroOnly.recommendedTrimEnd, 0.01);
        assertEquals(1310.0, outroOnly.outroStart, 0.01);
    }

    @Test
    void parseChaptersJson_returnsEmptyForGenericChapterTitles() {
        String genericJson = """
                {
                  "format": { "duration": "1440.0" },
                  "chapters": [
                    { "start_time": "0.0", "end_time": "90.0", "tags": { "title": "Chapter 01" } },
                    { "start_time": "90.0", "end_time": "1350.0", "tags": { "title": "Chapter 02" } },
                    { "start_time": "1350.0", "end_time": "1440.0", "tags": { "title": "Chapter 03" } }
                  ]
                }
                """;

        ChapterDetector detector = new ChapterDetector("ffprobe");
        assertTrue(detector.parseChaptersJson(genericJson, 0.0).isEmpty());
    }

    @Test
    void parseChaptersJson_handlesMalformedOrEmptyJsonGracefully() {
        ChapterDetector detector = new ChapterDetector("ffprobe");
        assertTrue(detector.parseChaptersJson(null, 0.0).isEmpty());
        assertTrue(detector.parseChaptersJson("   ", 0.0).isEmpty());
        assertTrue(detector.parseChaptersJson("{broken-json", 0.0).isEmpty());
        assertTrue(detector.parseChaptersJson("{\"chapters\":[]}", 1400.0).isEmpty());
    }

    @Test
    void chapterDetectStrategy_usesDetectedBoundsAndExplicitBoundsAndHandlesMiss(@TempDir Path tempDir) throws Exception {
        Path dummyVideo = tempDir.resolve("ep1.mkv");
        Files.writeString(dummyVideo, "dummy");

        AtomicReference<String> recordedCall = new AtomicReference<>();
        TrimFacade fakeFacade = new TrimFacade() {
            @Override
            public boolean trimVideo(String inputPath, String outputPath, double startTime, double endTime) {
                recordedCall.set(String.format(Locale.US, "%s->%s:%.1f-%.1f", inputPath, outputPath, startTime, endTime));
                return true;
            }
        };

        ChapterDetector stubHitDetector = new ChapterDetector("ffprobe") {
            @Override
            public Optional<VolumeAnalyzer.IntroOutroResult> detectIntroOutro(File videoFile, double fallbackDuration) {
                return Optional.of(new VolumeAnalyzer.IntroOutroResult(0, 90, 1320, 1410, 90, 1320, 1410));
            }
        };

        ChapterDetectStrategy hitStrategy = new ChapterDetectStrategy(fakeFacade, stubHitDetector);
        assertTrue(hitStrategy.trim(dummyVideo.toString(), "out.mkv", 0.0, 0.0));
        assertTrue(recordedCall.get().endsWith(":90.0-1320.0"));

        // Explicit bounds bypass auto-detection
        assertTrue(hitStrategy.trim(dummyVideo.toString(), "out2.mkv", 45.0, 1200.0));
        assertTrue(recordedCall.get().endsWith(":45.0-1200.0"));

        // Miss returns false without calling TrimFacade
        ChapterDetector stubMissDetector = new ChapterDetector("ffprobe") {
            @Override
            public Optional<VolumeAnalyzer.IntroOutroResult> detectIntroOutro(File videoFile, double fallbackDuration) {
                return Optional.empty();
            }
        };
        recordedCall.set(null);
        ChapterDetectStrategy missStrategy = new ChapterDetectStrategy(fakeFacade, stubMissDetector);
        assertFalse(missStrategy.trim(dummyVideo.toString(), "out3.mkv", 0.0, 0.0));
        assertNull(recordedCall.get());
    }
}
