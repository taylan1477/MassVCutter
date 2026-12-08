import io.github.taylan1477.massvideocutter.core.SubtitleDetectStrategy;
import io.github.taylan1477.massvideocutter.core.SubtitleDetector;
import io.github.taylan1477.massvideocutter.core.SubtitleDetector.SubtitleCue;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SubtitleDetectorTest {

    private final SubtitleDetector detector = new SubtitleDetector();

    @Test
    void parseSrt_supportsCommaAndDotMilliseconds() {
        String srt = """
                1
                00:01:05,250 --> 00:01:10,500
                Opening Theme

                2
                00:21:30.125 --> 00:22:59.000 X1:0 Y1:0
                Ending
                Line Two
                """;

        List<SubtitleCue> cues = detector.parseSrt(srt);

        assertEquals(2, cues.size());
        assertEquals(65.250, cues.get(0).startSeconds(), 1e-6);
        assertEquals(70.500, cues.get(0).endSeconds(), 1e-6);
        assertEquals("", cues.get(0).styleOrLabel());
        assertEquals("Opening Theme", cues.get(0).text());

        assertEquals(1290.125, cues.get(1).startSeconds(), 1e-6);
        assertEquals(1379.000, cues.get(1).endSeconds(), 1e-6);
        assertEquals("Ending\nLine Two", cues.get(1).text());
    }

    @Test
    void parseAss_supportsOpEdStylesAndOpeningEndingText() {
        String ass = """
                [Script Info]
                Title: Episode 1

                [Events]
                Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
                Dialogue: 0,0:00:30.00,0:01:15.50,OP,,0,0,0,,{\\fad(200,200)}First verse, lyric
                Dialogue: 0,0:01:16.00,0:02:00.00,OP,,0,0,0,,Second verse
                Dialogue: 0,0:10:00.00,0:10:04.00,Default,,0,0,0,,Regular dialogue
                Dialogue: 0,0:21:30.00,0:23:00.00,ED,,0,0,0,,Credits roll
                Dialogue: 0,0:23:05.00,0:23:20.00,Default,,0,0,0,,Ending preview
                """;

        List<SubtitleCue> cues = detector.parseAss(ass);

        assertEquals(5, cues.size());
        assertEquals("OP", cues.get(0).styleOrLabel());
        assertEquals(30.0, cues.get(0).startSeconds(), 1e-6);
        assertEquals(75.5, cues.get(0).endSeconds(), 1e-6);
        assertEquals("First verse, lyric", cues.get(0).text());

        Optional<VolumeAnalyzer.IntroOutroResult> resultOpt = detector.detectFromCues(cues, 1440.0);
        assertTrue(resultOpt.isPresent());

        VolumeAnalyzer.IntroOutroResult result = resultOpt.get();
        assertEquals(30.0, result.introStart, 1e-6);
        assertEquals(120.0, result.introEnd, 1e-6);
        assertEquals(1290.0, result.outroStart, 1e-6);
        assertEquals(1400.0, result.outroEnd, 1e-6);
        assertEquals(120.0, result.recommendedTrimStart, 1e-6);
        assertEquals(1290.0, result.recommendedTrimEnd, 1e-6);
    }

    @Test
    void detectFromCues_matchesOpeningAndEndingTextMarkersAndIgnoresMiddleDialogue() {
        List<SubtitleCue> cues = List.of(
                new SubtitleCue(15.0, 105.0, "Default", "Opening Credits"),
                new SubtitleCue(600.0, 605.0, "Default", "Opening the door now"),
                new SubtitleCue(1260.0, 1350.0, "Default", "Ending Theme")
        );

        Optional<VolumeAnalyzer.IntroOutroResult> resultOpt = detector.detectFromCues(cues, 1440.0);
        assertTrue(resultOpt.isPresent());

        VolumeAnalyzer.IntroOutroResult result = resultOpt.get();
        assertEquals(15.0, result.introStart, 1e-6);
        assertEquals(105.0, result.introEnd, 1e-6);
        assertEquals(1260.0, result.outroStart, 1e-6);
        assertEquals(1350.0, result.outroEnd, 1e-6);
    }

    @Test
    void findSidecarAndDetectIntroOutro_endToEndOnTempFiles(@TempDir Path tempDir) throws Exception {
        Path videoPath = tempDir.resolve("episode_01.mkv");
        Files.createFile(videoPath);

        Path srtPath = tempDir.resolve("episode_01.srt");
        Files.writeString(srtPath, """
                1
                00:00:20,000 --> 00:01:50,000
                Intro sequence

                2
                00:22:00,000 --> 00:23:30,000
                Outro sequence
                """);

        Optional<File> foundSrt = detector.findSidecarSubtitle(videoPath.toFile());
        assertTrue(foundSrt.isPresent());
        assertEquals(srtPath.toFile().getAbsolutePath(), foundSrt.get().getAbsolutePath());

        // .ass takes precedence over .srt when both exist
        Path assPath = tempDir.resolve("episode_01.ass");
        Files.writeString(assPath, """
                [Events]
                Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
                Dialogue: 0,0:00:10.00,0:01:40.00,OP,,0,0,0,,OP lyrics
                Dialogue: 0,0:21:40.00,0:23:10.00,ED,,0,0,0,,ED lyrics
                """);

        Optional<File> foundAss = detector.findSidecarSubtitle(videoPath.toFile());
        assertTrue(foundAss.isPresent());
        assertEquals(assPath.toFile().getAbsolutePath(), foundAss.get().getAbsolutePath());

        Optional<VolumeAnalyzer.IntroOutroResult> resultOpt =
                detector.detectIntroOutro(videoPath.toFile(), 1440.0);
        assertTrue(resultOpt.isPresent());

        VolumeAnalyzer.IntroOutroResult result = resultOpt.get();
        assertEquals(10.0, result.introStart, 1e-6);
        assertEquals(100.0, result.introEnd, 1e-6);
        assertEquals(1300.0, result.outroStart, 1e-6);
        assertEquals(1390.0, result.outroEnd, 1e-6);
        assertEquals(100.0, result.recommendedTrimStart, 1e-6);
        assertEquals(1300.0, result.recommendedTrimEnd, 1e-6);
    }

    @Test
    void subtitleDetectStrategy_usesExplicitBoundsOrDetectedSubtitleBounds(@TempDir Path tempDir) throws Exception {
        RecordingTrimFacade facade = new RecordingTrimFacade();
        Path videoPath = tempDir.resolve("show_ep2.mp4");
        Files.createFile(videoPath);
        Path outputPath = tempDir.resolve("show_ep2_trimmed.mp4");

        // Explicit bounds take precedence without invoking detector
        SubtitleDetectStrategy explicitStrategy = new SubtitleDetectStrategy(facade, new SubtitleDetector() {
            @Override
            public Optional<VolumeAnalyzer.IntroOutroResult> detectIntroOutro(File videoFile, double videoDuration) {
                fail("Detector should not be called when explicit bounds are provided");
                return Optional.empty();
            }
        });

        assertTrue(explicitStrategy.trim(videoPath.toString(), outputPath.toString(), 45.0, 1200.0));
        assertEquals(1, facade.callCount);
        assertEquals(45.0, facade.lastStart, 1e-6);
        assertEquals(1200.0, facade.lastEnd, 1e-6);

        // Without explicit bounds, falls back to SubtitleDetector on sidecar file
        Files.writeString(tempDir.resolve("show_ep2.srt"), """
                1
                00:00:05,000 --> 00:01:35,000
                Opening

                2
                00:21:00,000 --> 00:22:30,000
                Ending
                """);

        RecordingTrimFacade detectedFacade = new RecordingTrimFacade();
        SubtitleDetectStrategy autoStrategy = new SubtitleDetectStrategy(detectedFacade);

        assertTrue(autoStrategy.trim(videoPath.toString(), outputPath.toString(), 0.0, 1440.0));
        assertEquals(1, detectedFacade.callCount);
        assertEquals(95.0, detectedFacade.lastStart, 1e-6);
        assertEquals(1260.0, detectedFacade.lastEnd, 1e-6);
    }

    @Test
    void subtitleDetectStrategy_returnsFalseWhenNoSubtitlesFound(@TempDir Path tempDir) throws Exception {
        RecordingTrimFacade facade = new RecordingTrimFacade();
        Path videoPath = tempDir.resolve("no_subs.mp4");
        Files.createFile(videoPath);

        SubtitleDetectStrategy strategy = new SubtitleDetectStrategy(facade, new SubtitleDetector() {
            @Override
            public Optional<VolumeAnalyzer.IntroOutroResult> detectIntroOutro(File videoFile, double videoDuration) {
                return Optional.empty();
            }
        });

        assertFalse(strategy.trim(videoPath.toString(), tempDir.resolve("out.mp4").toString(), 0.0, 0.0));
        assertEquals(0, facade.callCount);
    }

    private static final class RecordingTrimFacade extends TrimFacade {
        int callCount = 0;
        double lastStart;
        double lastEnd;

        @Override
        public boolean trimVideo(String inputPath, String outputPath, double startSeconds, double endSeconds) {
            callCount++;
            lastStart = startSeconds;
            lastEnd = endSeconds;
            return true;
        }
    }
}
