import io.github.taylan1477.massvideocutter.core.SegmentCalculator;
import io.github.taylan1477.massvideocutter.core.TrimFacade;
import io.github.taylan1477.massvideocutter.core.ffmpeg.FFmpegWrapper;
import io.github.taylan1477.massvideocutter.core.ffmpeg.KeyframeProber;
import io.github.taylan1477.massvideocutter.core.ffmpeg.MultiSegmentCutter;
import io.github.taylan1477.massvideocutter.core.ffmpeg.SmartCutEngine;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SmartCutEngineTest {

    @Test
    void parseStreamProfileJson_parsesH264AacAndIgnoresAttachedPic() {
        String json = """
                {
                  "streams": [
                    {
                      "index": 0,
                      "codec_type": "video",
                      "codec_name": "mjpeg",
                      "disposition": { "attached_pic": 1 }
                    },
                    {
                      "index": 1,
                      "codec_type": "video",
                      "codec_name": "h264",
                      "profile": "High",
                      "pix_fmt": "yuv420p",
                      "r_frame_rate": "25/1",
                      "time_base": "1/90000",
                      "disposition": { "attached_pic": 0 }
                    },
                    {
                      "index": 2,
                      "codec_type": "audio",
                      "codec_name": "aac",
                      "sample_rate": "44100",
                      "channels": 2
                    }
                  ]
                }
                """;

        Optional<KeyframeProber.StreamProfile> opt = KeyframeProber.parseStreamProfileJson(json);
        assertTrue(opt.isPresent());
        KeyframeProber.StreamProfile p = opt.get();
        assertEquals("h264", p.videoCodec());
        assertEquals("High", p.videoProfile());
        assertEquals("yuv420p", p.pixFmt());
        assertEquals("25/1", p.frameRate());
        assertEquals(90000, p.videoTimescale());
        assertTrue(p.hasAudio());
        assertEquals("aac", p.audioCodec());
        assertEquals(44100, p.audioSampleRate());
        assertEquals(2, p.audioChannels());
        assertFalse(p.hasSubtitles());
    }

    @Test
    void parseStreamProfileJson_parsesHevc10BitOpusAndSubtitles() {
        String json = """
                {
                  "streams": [
                    {
                      "index": 0,
                      "codec_type": "video",
                      "codec_name": "hevc",
                      "profile": "Main 10",
                      "pix_fmt": "yuv420p10le",
                      "r_frame_rate": "24000/1001",
                      "time_base": "1/1000"
                    },
                    {
                      "index": 1,
                      "codec_type": "audio",
                      "codec_name": "opus",
                      "sample_rate": "48000",
                      "channels": 2
                    },
                    {
                      "index": 2,
                      "codec_type": "subtitle",
                      "codec_name": "subrip"
                    }
                  ]
                }
                """;

        Optional<KeyframeProber.StreamProfile> opt = KeyframeProber.parseStreamProfileJson(json);
        assertTrue(opt.isPresent());
        KeyframeProber.StreamProfile p = opt.get();
        assertEquals("hevc", p.videoCodec());
        assertEquals("Main 10", p.videoProfile());
        assertEquals("yuv420p10le", p.pixFmt());
        assertEquals("24000/1001", p.frameRate());
        assertEquals(1000, p.videoTimescale());
        assertTrue(p.hasAudio());
        assertEquals("opus", p.audioCodec());
        assertEquals(48000, p.audioSampleRate());
        assertEquals(2, p.audioChannels());
        assertTrue(p.hasSubtitles());
    }

    @Test
    void parseKeyframeCsv_filtersKeyframesHandlesNaPtsSortsAndDeduplicates() {
        String csv = """
                86.400000,86.360000,K__
                84.080000,84.000000,___
                N/A,88.800000,K__
                84.000000,N/A,K__
                86.400000,86.360000,K__
                -1.000000,-1.000000,K__
                """;

        List<Double> keyframes = KeyframeProber.parseKeyframeCsv(csv);
        assertEquals(List.of(84.0, 86.4, 88.8), keyframes);
    }

    @Test
    void planRange_handlesZeroKeyframeAlignedMidGopShortGopAndEmptyFallback() {
        // Starts at 0 -> direct stream copy
        List<SmartCutEngine.CutPiece> atZero = SmartCutEngine.planRange(
                new SegmentCalculator.TimeRange(0.0, 90.0), List.of(0.0, 2.4));
        assertEquals(List.of(new SmartCutEngine.CutPiece(0.0, 90.0, SmartCutEngine.CutMode.COPY)), atZero);

        // Aligned within 0.05s of keyframe -> snaps to keyframe COPY
        List<SmartCutEngine.CutPiece> aligned = SmartCutEngine.planRange(
                new SegmentCalculator.TimeRange(84.02, 1400.0), List.of(84.0, 86.4));
        assertEquals(List.of(new SmartCutEngine.CutPiece(84.0, 1400.0, SmartCutEngine.CutMode.COPY)), aligned);

        // Mid-GOP start -> REENCODE [85.0, 86.4] + COPY [86.4, 1400.0]
        List<SmartCutEngine.CutPiece> midGop = SmartCutEngine.planRange(
                new SegmentCalculator.TimeRange(85.0, 1400.0), List.of(84.0, 86.4, 88.8));
        assertEquals(List.of(
                new SmartCutEngine.CutPiece(85.0, 86.4, SmartCutEngine.CutMode.REENCODE),
                new SmartCutEngine.CutPiece(86.4, 1400.0, SmartCutEngine.CutMode.COPY)
        ), midGop);

        // Short slice smaller than GOP -> single REENCODE
        List<SmartCutEngine.CutPiece> shortSlice = SmartCutEngine.planRange(
                new SegmentCalculator.TimeRange(85.0, 86.5), List.of(84.0, 86.4, 88.8));
        assertEquals(List.of(new SmartCutEngine.CutPiece(85.0, 86.5, SmartCutEngine.CutMode.REENCODE)), shortSlice);

        // Empty keyframes -> safe COPY fallback
        List<SmartCutEngine.CutPiece> fallback = SmartCutEngine.planRange(
                new SegmentCalculator.TimeRange(85.0, 1400.0), List.of());
        assertEquals(List.of(new SmartCutEngine.CutPiece(85.0, 1400.0, SmartCutEngine.CutMode.COPY)), fallback);
    }

    @Test
    void buildCommands_matchH264Mp4AndHevc10BitMkvStreamLayouts() {
        KeyframeProber.StreamProfile h264Mp4 = new KeyframeProber.StreamProfile(
                "h264", "High", "yuv420p", "25/1", 90000,
                true, "aac", 44100, 2, false
        );

        List<String> reencodeMp4 = SmartCutEngine.buildReencodeBoundaryCommand(
                "ffmpeg", "in.mp4", "part_0.mp4", 85.0, 86.4, h264Mp4);
        assertEquals("80.000", reencodeMp4.get(reencodeMp4.indexOf("-ss") + 1));
        assertTrue(reencodeMp4.indexOf("-i") > reencodeMp4.indexOf("-ss"));
        assertTrue(reencodeMp4.contains("-c:v") && "libx264".equals(reencodeMp4.get(reencodeMp4.indexOf("-c:v") + 1)));
        assertTrue(reencodeMp4.contains("-profile:v") && "high".equals(reencodeMp4.get(reencodeMp4.indexOf("-profile:v") + 1)));
        assertTrue(reencodeMp4.contains("-video_track_timescale")
                && "90000".equals(reencodeMp4.get(reencodeMp4.indexOf("-video_track_timescale") + 1)));
        assertTrue(reencodeMp4.contains("-c:a") && "aac".equals(reencodeMp4.get(reencodeMp4.indexOf("-c:a") + 1)));
        assertFalse(reencodeMp4.contains("-c:s"));

        List<String> copyMp4 = SmartCutEngine.buildCopySliceCommand(
                "ffmpeg", "in.mp4", "part_1.mp4", 86.4, 120.0, h264Mp4);
        assertTrue(copyMp4.contains("0:v:0") && copyMp4.contains("0:a?") && !copyMp4.contains("0:s?"));
        assertEquals("81.400", copyMp4.get(copyMp4.indexOf("-ss") + 1));
        assertTrue(copyMp4.lastIndexOf("-ss") > copyMp4.indexOf("-i"));

        KeyframeProber.StreamProfile hevcMkv = new KeyframeProber.StreamProfile(
                "hevc", "Main 10", "yuv420p10le", "24000/1001", 1000,
                true, "opus", 48000, 2, true
        );
        List<String> reencodeMkv = SmartCutEngine.buildReencodeBoundaryCommand(
                "ffmpeg", "in.mkv", "part_0.mkv", 85.0, 87.0, hevcMkv);
        assertTrue(reencodeMkv.contains("-c:v") && "libx265".equals(reencodeMkv.get(reencodeMkv.indexOf("-c:v") + 1)));
        assertTrue(reencodeMkv.contains("-pix_fmt") && "yuv420p10le".equals(reencodeMkv.get(reencodeMkv.indexOf("-pix_fmt") + 1)));
        assertTrue(reencodeMkv.contains("-c:a") && "libopus".equals(reencodeMkv.get(reencodeMkv.indexOf("-c:a") + 1)));
        assertTrue(reencodeMkv.contains("0:s?") && reencodeMkv.contains("-c:s"));
        assertFalse(reencodeMkv.contains("-video_track_timescale"));

        List<String> copyMkv = SmartCutEngine.buildCopySliceCommand(
                "ffmpeg", "in.mkv", "part_1.mkv", 87.0, 140.0, hevcMkv);
        assertTrue(copyMkv.contains("0:v:0") && copyMkv.contains("0:a?") && copyMkv.contains("0:s?"));
    }

    @Test
    void smartCut_orchestratesReencodeCopyConcatAndCleansTempDirs(@TempDir Path tempDir) {
        KeyframeProber.StreamProfile profile = new KeyframeProber.StreamProfile(
                "h264", "High", "yuv420p", "25/1", 1000,
                true, "aac", 44100, 2, true
        );
        KeyframeProber stubProber = new KeyframeProber("ffprobe") {
            @Override
            public Optional<StreamProfile> probeStreamProfile(String inputPath) {
                return Optional.of(profile);
            }

            @Override
            public List<Double> findKeyframesNear(String inputPath, double targetSec, double windowSec) {
                return List.of(84.0, 86.4, 88.8);
            }
        };

        List<List<String>> executed = new ArrayList<>();
        List<Path> observedPartDirs = new ArrayList<>();
        SmartCutEngine engine = new SmartCutEngine("ffmpeg", stubProber, new MultiSegmentCutter("ffmpeg")) {
            @Override
            protected boolean runCommand(List<String> command) {
                executed.add(command);
                String outArg = command.get(command.size() - 1);
                Path outPath = Path.of(outArg);
                if (outPath.getParent() != null && outPath.getFileName().toString().startsWith("part_")) {
                    observedPartDirs.add(outPath.getParent());
                }
                try {
                    Files.writeString(outPath, "stub-media");
                } catch (IOException e) {
                    fail(e);
                }
                return true;
            }
        };

        Path output = tempDir.resolve("result.mkv");
        boolean ok = engine.smartCut("episode.mkv", output.toString(),
                List.of(new SegmentCalculator.TimeRange(85.0, 120.0)));

        assertTrue(ok);
        assertEquals(3, executed.size());
        assertTrue(executed.get(0).contains("libx264"));
        assertTrue(executed.get(1).contains("copy"));
        assertTrue(executed.get(2).contains("concat"));
        assertFalse(observedPartDirs.isEmpty());
        assertFalse(Files.exists(observedPartDirs.get(0)), "Temp directory should be cleaned up on success");

        // Verify cleanup even when a middle command fails
        AtomicInteger callCount = new AtomicInteger(0);
        List<Path> failedTempDirs = new ArrayList<>();
        SmartCutEngine failingEngine = new SmartCutEngine("ffmpeg", stubProber, new MultiSegmentCutter("ffmpeg")) {
            @Override
            protected boolean runCommand(List<String> command) {
                Path outPath = Path.of(command.get(command.size() - 1));
                if (outPath.getParent() != null && outPath.getFileName().toString().startsWith("part_")) {
                    failedTempDirs.add(outPath.getParent());
                }
                if (callCount.incrementAndGet() == 2) {
                    return false;
                }
                try {
                    Files.writeString(outPath, "stub-media");
                } catch (IOException e) {
                    fail(e);
                }
                return true;
            }
        };

        assertFalse(failingEngine.smartCut("episode.mkv", tempDir.resolve("fail.mkv").toString(),
                List.of(new SegmentCalculator.TimeRange(85.0, 120.0))));
        assertFalse(failedTempDirs.isEmpty());
        assertFalse(Files.exists(failedTempDirs.get(0)), "Temp directory must be cleaned up on failure");
    }

    @Test
    void smartCut_fallsBackToMultiSegmentCutterOnUnsupportedCodec() {
        KeyframeProber.StreamProfile unsupported = new KeyframeProber.StreamProfile(
                "av1", "Main", "yuv420p", "24/1", 1000,
                true, "opus", 48000, 2, false
        );
        KeyframeProber stubProber = new KeyframeProber("ffprobe") {
            @Override
            public Optional<StreamProfile> probeStreamProfile(String inputPath) {
                return Optional.of(unsupported);
            }
        };
        AtomicBoolean fallbackCalled = new AtomicBoolean(false);
        MultiSegmentCutter stubFallback = new MultiSegmentCutter("ffmpeg") {
            @Override
            public boolean cutSegments(String inputPath, String outputPath, List<SegmentCalculator.TimeRange> keptRanges) {
                fallbackCalled.set(true);
                return true;
            }
        };

        SmartCutEngine engine = new SmartCutEngine("ffmpeg", stubProber, stubFallback);
        assertTrue(engine.smartCut("ep_av1.mkv", "out.mkv",
                List.of(new SegmentCalculator.TimeRange(10.0, 100.0))));
        assertTrue(fallbackCalled.get());
    }

    @Test
    void trimFacadeAndAppSettings_routeSmartCutAndPersistFlag(@TempDir Path tempDir) {
        AtomicBoolean smartCutCalled = new AtomicBoolean(false);
        AtomicBoolean copyCalled = new AtomicBoolean(false);

        SmartCutEngine stubSmart = new SmartCutEngine("ffmpeg", null, null) {
            @Override
            public boolean smartCut(String inputPath, String outputPath, List<SegmentCalculator.TimeRange> keptRanges) {
                smartCutCalled.set(true);
                return true;
            }
        };
        FFmpegWrapper stubWrapper = new FFmpegWrapper() {
            @Override
            public boolean trimVideo(String inputPath, String outputPath, String startTime, String duration) {
                copyCalled.set(true);
                return true;
            }
        };

        TrimFacade smartOn = new TrimFacade(stubWrapper, stubSmart, () -> true);
        assertTrue(smartOn.trimVideo("in.mkv", "out.mkv", 85.0, 1400.0));
        assertTrue(smartCutCalled.get());
        assertFalse(copyCalled.get());

        smartCutCalled.set(false);
        TrimFacade smartOff = new TrimFacade(stubWrapper, stubSmart, () -> false);
        assertTrue(smartOff.trimVideo("in.mkv", "out.mkv", 85.0, 1400.0));
        assertFalse(smartCutCalled.get());
        assertTrue(copyCalled.get());

        smartCutCalled.set(false);
        assertTrue(smartOn.trimMultiSegment("in.mkv", "out.mkv", 1500.0,
                List.of(new SkipSegment(90.0, 180.0, SkipSegment.SegmentType.OP))));
        assertTrue(smartCutCalled.get());

        Path emptyCfgFile = tempDir.resolve("empty_config.json");
        Path cfgFile = tempDir.resolve("config.json");
        AppSettings settings = AppSettings.getInstance();
        boolean prevSmartCut = settings.isSmartCutEnabled();
        try {
            Files.writeString(emptyCfgFile, "{}");
            settings.setSmartCutEnabled(false);
            settings.loadFrom(emptyCfgFile);
            assertTrue(settings.isSmartCutEnabled(), "Default smartCutEnabled should be true when omitted");

            settings.setSmartCutEnabled(false);
            settings.saveTo(cfgFile);
            settings.setSmartCutEnabled(true);
            assertTrue(settings.isSmartCutEnabled());
            settings.loadFrom(cfgFile);
            assertFalse(settings.isSmartCutEnabled());
        } catch (IOException e) {
            fail(e);
        } finally {
            settings.setSmartCutEnabled(prevSmartCut);
        }
    }
}
