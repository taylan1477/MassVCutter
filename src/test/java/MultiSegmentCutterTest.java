import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.taylan1477.massvideocutter.core.SegmentCalculator;
import io.github.taylan1477.massvideocutter.core.SegmentCalculator.TimeRange;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.ffmpeg.MultiSegmentCutter;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.model.SkipSegment.SegmentType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MultiSegmentCutterTest {

    @Test
    void computeKeptRanges_preservesColdOpenMainAndPostCredits() {
        List<SkipSegment> skips = List.of(
                new SkipSegment(90.0, 180.0, SegmentType.OP),
                new SkipSegment(1300.0, 1390.0, SegmentType.ED)
        );

        List<TimeRange> kept = SegmentCalculator.computeKeptRanges(1440.0, skips);

        assertEquals(3, kept.size());
        assertEquals(new TimeRange(0.0, 90.0), kept.get(0));
        assertEquals(new TimeRange(180.0, 1300.0), kept.get(1));
        assertEquals(new TimeRange(1390.0, 1440.0), kept.get(2));
        assertEquals(180.0, SegmentCalculator.totalSkippedSeconds(1440.0, skips), 0.01);
    }

    @Test
    void computeKeptRanges_mergesOverlappingAndAdjacentSkipSegments() {
        List<SkipSegment> skips = List.of(
                new SkipSegment(1300.0, 1389.9, SegmentType.ED),
                new SkipSegment(1390.0, 1415.0, SegmentType.PREVIEW),
                new SkipSegment(0.0, 40.0, SegmentType.RECAP),
                new SkipSegment(35.0, 120.0, SegmentType.OP)
        );

        List<TimeRange> kept = SegmentCalculator.computeKeptRanges(1440.0, skips);

        assertEquals(2, kept.size());
        assertEquals(new TimeRange(120.0, 1300.0), kept.get(0));
        assertEquals(new TimeRange(1415.0, 1440.0), kept.get(1));
    }

    @Test
    void computeKeptRanges_singleOuterCutReturnsSingleRange() {
        List<SkipSegment> skips = List.of(
                new SkipSegment(0.0, 90.0, SegmentType.OP),
                new SkipSegment(1320.0, 1440.0, SegmentType.ED)
        );

        List<TimeRange> kept = SegmentCalculator.computeKeptRanges(1440.0, skips);

        assertEquals(1, kept.size());
        assertEquals(90.0, kept.get(0).start(), 0.01);
        assertEquals(1320.0, kept.get(0).end(), 0.01);
    }

    @Test
    void fromIntroOutro_preservesColdOpenAndPostCreditsWhenPresent() {
        VolumeAnalyzer.IntroOutroResult coldOpenResult =
                new VolumeAnalyzer.IntroOutroResult(90.0, 180.0, 1300.0, 1390.0, 180.0, 1300.0, 1440.0);

        List<SkipSegment> segments = SegmentCalculator.fromIntroOutro(coldOpenResult);
        assertEquals(2, segments.size());
        assertEquals(new SkipSegment(90.0, 180.0, SegmentType.OP), segments.get(0));
        assertEquals(new SkipSegment(1300.0, 1390.0, SegmentType.ED), segments.get(1));

        List<TimeRange> kept = SegmentCalculator.computeKeptRanges(1440.0, segments);
        assertEquals(3, kept.size());
    }

    @Test
    void buildSliceAndConcatCommands_followOpenaMontageBestPractices(@TempDir Path tempDir) {
        List<String> sliceCmd = MultiSegmentCutter.buildSliceCommand(
                "ffmpeg", "ep1.mkv", "part_0.mkv", 180.5, 1300.0);

        int ssIdx = sliceCmd.indexOf("-ss");
        int inputIdx = sliceCmd.indexOf("-i");
        assertTrue(ssIdx > 0 && inputIdx > ssIdx, "-ss must precede -i");
        assertEquals("180.500", sliceCmd.get(ssIdx + 1));
        assertEquals("1119.500", sliceCmd.get(sliceCmd.indexOf("-t") + 1));
        assertTrue(sliceCmd.contains("-c") && "copy".equals(sliceCmd.get(sliceCmd.indexOf("-c") + 1)));
        assertTrue(sliceCmd.contains("-avoid_negative_ts")
                && "make_zero".equals(sliceCmd.get(sliceCmd.indexOf("-avoid_negative_ts") + 1)));

        List<String> concatCmd = MultiSegmentCutter.buildConcatCommand("ffmpeg", "concat.txt", "out.mkv");
        assertTrue(concatCmd.contains("-f") && "concat".equals(concatCmd.get(concatCmd.indexOf("-f") + 1)));
        assertFalse(concatCmd.contains("-safe"), "Must not pass unsafe -safe 0 option");
        assertTrue(concatCmd.contains("-protocol_whitelist")
                && "file,pipe".equals(concatCmd.get(concatCmd.indexOf("-protocol_whitelist") + 1)));
        assertTrue(concatCmd.contains("-c") && "copy".equals(concatCmd.get(concatCmd.indexOf("-c") + 1)));

        String listBody = MultiSegmentCutter.formatConcatListFile(
                List.of(tempDir.resolve("a's_part_0.mkv"), tempDir.resolve("part_1.mkv")));
        assertTrue(listBody.contains("file 'a'\\''s_part_0.mkv'"));
        assertTrue(listBody.contains("file 'part_1.mkv'"));
        assertFalse(listBody.contains("\\a"));

        String crossDirList = MultiSegmentCutter.formatConcatListFile(
                List.of(tempDir.resolve("sub1").resolve("a's_part_0.mkv"), tempDir.resolve("sub2").resolve("part_1.mkv")));
        assertFalse(crossDirList.contains("\\a"));
        assertTrue(crossDirList.contains("/sub1/"));
        assertThrows(IllegalArgumentException.class, () ->
                MultiSegmentCutter.formatConcatListFile(List.of(Path.of("evil\nfile 'http://x'"), Path.of("part_1.mkv"))));
    }

    @Test
    void episodeTrimJsonRoundTrip_preservesOptionalSkipSegmentsAndRemainsV1Compatible() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        // v1 episode without skipSegments omits field cleanly
        EpisodeTrim v1 = new EpisodeTrim(1, 1440.0);
        v1.setIntroEnd(90.0);
        String v1Json = mapper.writeValueAsString(v1);
        assertFalse(v1Json.contains("skipSegments"));

        // v2 episode with skipSegments round-trips cleanly
        EpisodeTrim v2 = new EpisodeTrim(2, 1440.0);
        v2.setSkipSegments(List.of(
                new SkipSegment(90.0, 180.0, SegmentType.OP),
                new SkipSegment(1300.0, 1390.0, SegmentType.ED)
        ));
        String v2Json = mapper.writeValueAsString(v2);
        EpisodeTrim decoded = mapper.readValue(v2Json, EpisodeTrim.class);

        assertNotNull(decoded.getSkipSegments());
        assertEquals(2, decoded.getSkipSegments().size());
        assertEquals(SegmentType.OP, decoded.getSkipSegments().get(0).type());
        assertEquals(90.0, decoded.getSkipSegments().get(0).start(), 0.01);
        assertEquals(1390.0, decoded.getSkipSegments().get(1).end(), 0.01);
    }

    @Test
    void parseTimestamp_supportsMmSsHhMmSsAndPlainSeconds() {
        assertEquals(1300.0, SegmentCalculator.parseTimestamp("21:40"), 0.001);
        assertEquals(90.5, SegmentCalculator.parseTimestamp("01:30.5"), 0.001);
        assertEquals(3735.0, SegmentCalculator.parseTimestamp("1:02:15"), 0.001);
        assertEquals(90.0, SegmentCalculator.parseTimestamp("90"), 0.001);
        assertEquals(90.5, SegmentCalculator.parseTimestamp("90,5"), 0.001);

        assertTrue(Double.isNaN(SegmentCalculator.parseTimestamp("abc")));
        assertTrue(Double.isNaN(SegmentCalculator.parseTimestamp("1:75")));
        assertTrue(Double.isNaN(SegmentCalculator.parseTimestamp("-5")));
        assertTrue(Double.isNaN(SegmentCalculator.parseTimestamp("")));
        assertTrue(Double.isNaN(SegmentCalculator.parseTimestamp("1:2:3:4")));
    }

    @Test
    void normalizeDeadZones_absorbsShortLeadingDeadZoneBeforeOpAndPreservesRealColdOpen() {
        List<SkipSegment> threeSecLead = List.of(new SkipSegment(3.0, 90.0, SegmentType.OP));
        List<SkipSegment> normalized3 = SegmentCalculator.normalizeDeadZones(1440.0, threeSecLead);
        assertEquals(0.0, normalized3.get(0).start(), 0.001);
        List<TimeRange> kept3 = SegmentCalculator.computeKeptRanges(1440.0, threeSecLead);
        assertEquals(List.of(new TimeRange(90.0, 1440.0)), kept3);

        List<SkipSegment> exact5SecLead = List.of(new SkipSegment(5.0, 90.0, SegmentType.OP));
        assertEquals(0.0, SegmentCalculator.normalizeDeadZones(1440.0, exact5SecLead).get(0).start(), 0.001);

        List<SkipSegment> realColdOpen = List.of(new SkipSegment(12.0, 102.0, SegmentType.OP));
        List<TimeRange> keptColdOpen = SegmentCalculator.computeKeptRanges(1440.0, realColdOpen);
        assertEquals(List.of(new TimeRange(0.0, 12.0), new TimeRange(102.0, 1440.0)), keptColdOpen);

        VolumeAnalyzer.IntroOutroResult fiveSecOp =
                new VolumeAnalyzer.IntroOutroResult(5.0, 90.0, 1300.0, 1436.0, 90.0, 1300.0, 1440.0);
        List<SkipSegment> from5 = SegmentCalculator.fromIntroOutro(fiveSecOp);
        assertEquals(0.0, from5.get(0).start(), 0.001);
        assertEquals(1440.0, from5.get(1).end(), 0.001);

        VolumeAnalyzer.IntroOutroResult sixSecOp =
                new VolumeAnalyzer.IntroOutroResult(6.0, 90.0, 1300.0, 1434.0, 90.0, 1300.0, 1440.0);
        List<SkipSegment> from6 = SegmentCalculator.fromIntroOutro(sixSecOp);
        assertEquals(6.0, from6.get(0).start(), 0.001);
        assertEquals(1434.0, from6.get(1).end(), 0.001);
    }
}
