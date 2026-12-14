import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.export.NonDestructiveExporter;
import io.github.taylan1477.massvideocutter.core.export.NonDestructiveExporter.ExportFormat;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.model.SkipSegment.SegmentType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NonDestructiveExporterTest {

    private static final List<SkipSegment> SAMPLE_SKIPS = List.of(
            new SkipSegment(90.0, 180.0, SegmentType.OP),
            new SkipSegment(1300.0, 1390.0, SegmentType.ED)
    );

    @Test
    void formatMpvEdl_emitsValidHeaderKeptSlicesAndUtf8ByteEscaping() {
        String asciiEdl = NonDestructiveExporter.formatMpvEdl("ep01.mkv", 1440.0, SAMPLE_SKIPS);
        List<String> lines = asciiEdl.lines().toList();
        assertEquals(4, lines.size());
        assertEquals("# mpv EDL v0", lines.get(0));
        assertEquals("ep01.mkv,0.000,90.000", lines.get(1));
        assertEquals("ep01.mkv,180.000,1120.000", lines.get(2));
        assertEquals("ep01.mkv,1390.000,50.000", lines.get(3));

        String turkishFilename = "Ghost in the Shell SAC 50. Bölüm.mkv";
        int expectedBytes = turkishFilename.getBytes(StandardCharsets.UTF_8).length;
        assertEquals(38, expectedBytes);

        String escapedEdl = NonDestructiveExporter.formatMpvEdl(turkishFilename, 1440.0, SAMPLE_SKIPS);
        assertTrue(escapedEdl.contains("%38%" + turkishFilename + ",0.000,90.000"));
        assertTrue(escapedEdl.contains("%38%" + turkishFilename + ",180.000,1120.000"));
    }

    @Test
    void formatKodiEdl_emitsTabSeparatedCommercialSkipAction3() {
        String kodi = NonDestructiveExporter.formatKodiEdl(1440.0, List.of(
                new SkipSegment(1300.0, 1390.0, SegmentType.ED),
                new SkipSegment(90.0, 180.0, SegmentType.OP)
        ));

        List<String> lines = kodi.lines().toList();
        assertEquals(2, lines.size());
        assertEquals("90.000\t180.000\t3", lines.get(0));
        assertEquals("1300.000\t1390.000\t3", lines.get(1));
    }

    @Test
    void formatJellyfinJson_serializesIntroOutroRecapPreviewTypes() throws Exception {
        List<SkipSegment> skips = List.of(
                new SkipSegment(15.0, 60.0, SegmentType.RECAP),
                new SkipSegment(90.0, 180.0, SegmentType.OP),
                new SkipSegment(1300.0, 1390.0, SegmentType.ED),
                new SkipSegment(1410.0, 1430.0, SegmentType.PREVIEW)
        );
        String json = NonDestructiveExporter.formatJellyfinJson("HxH_01.mkv", 1440.0, skips);
        JsonNode root = new ObjectMapper().readTree(json);

        assertEquals("HxH_01.mkv", root.get("episodeFile").asText());
        assertEquals(1440.0, root.get("durationSeconds").asDouble(), 0.001);
        JsonNode segments = root.get("segments");
        assertEquals(4, segments.size());
        assertEquals("Recap", segments.get(0).get("type").asText());
        assertEquals("Intro", segments.get(1).get("type").asText());
        assertEquals("Outro", segments.get(2).get("type").asText());
        assertEquals("Preview", segments.get(3).get("type").asText());
    }

    @Test
    void formatMkvChaptersXml_producesValidXmlWithNanosecondTimestamps() throws Exception {
        String xml = NonDestructiveExporter.formatMkvChaptersXml(1440.0, SAMPLE_SKIPS);
        Document doc = DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)));

        NodeList atoms = doc.getElementsByTagName("ChapterAtom");
        assertEquals(5, atoms.getLength());
        assertTrue(xml.contains("<ChapterTimeStart>00:00:00.000000000</ChapterTimeStart>"));
        assertTrue(xml.contains("<ChapterTimeEnd>00:01:30.000000000</ChapterTimeEnd>"));
        assertTrue(xml.contains("<ChapterString>Cold Open</ChapterString>"));
        assertTrue(xml.contains("<ChapterString>Opening</ChapterString>"));
        assertTrue(xml.contains("<ChapterString>Episode</ChapterString>"));
        assertTrue(xml.contains("<ChapterString>Ending</ChapterString>"));
        assertTrue(xml.contains("<ChapterString>Post-Credits</ChapterString>"));
    }

    @Test
    void formatFfmetadataChaptersAndInjectCommand_areValidAndLossless() {
        String ffmeta = NonDestructiveExporter.formatFfmetadataChapters(1440.0, SAMPLE_SKIPS);
        assertTrue(ffmeta.startsWith(";FFMETADATA1"));
        assertTrue(ffmeta.contains("TIMEBASE=1/1000"));
        assertTrue(ffmeta.contains("START=90000\nEND=180000\ntitle=Opening"));

        List<String> cmd = NonDestructiveExporter.buildMkvChapterInjectCommand(
                "ffmpeg", "in.mkv", "chapters.txt", "out.mkv");
        assertTrue(cmd.contains("-map_metadata") && "1".equals(cmd.get(cmd.indexOf("-map_metadata") + 1)));
        assertTrue(cmd.contains("-c") && "copy".equals(cmd.get(cmd.indexOf("-c") + 1)));
    }

    @Test
    void resolveSkipSegmentsAndExportToFile_writesSidecarsWithoutTouchingSource(@TempDir Path tempDir) throws Exception {
        Path video = tempDir.resolve("Episode 05.mkv");
        Files.writeString(video, "dummy-video-bytes");

        TrimStateStore store = new TrimStateStore();
        store.put(video.toFile(), new VolumeAnalyzer.IntroOutroResult(
                0.0, 90.0, 1320.0, 1410.0, 90.0, 1320.0, 1440.0));

        List<SkipSegment> resolved = NonDestructiveExporter.resolveSkipSegments(
                video.toFile(), store, 0.0, 0.0, 1440.0);
        assertEquals(2, resolved.size());
        assertEquals(SegmentType.OP, resolved.get(0).type());
        assertEquals(SegmentType.ED, resolved.get(1).type());

        Path edl = NonDestructiveExporter.exportToFile(video.toFile(), 1440.0, resolved, ExportFormat.MPV_EDL, null);
        Path json = NonDestructiveExporter.exportToFile(video.toFile(), 1440.0, resolved, ExportFormat.JELLYFIN_JSON, null);
        Path outSubDir = tempDir.resolve("chapters");
        Path xml = NonDestructiveExporter.exportToFile(video.toFile(), 1440.0, resolved, ExportFormat.MKV_CHAPTER_XML, outSubDir);

        assertEquals(tempDir.resolve("Episode 05.edl"), edl);
        assertEquals(tempDir.resolve("Episode 05.segments.json"), json);
        assertEquals(outSubDir.resolve("Episode 05.chapters.xml"), xml);
        assertTrue(Files.size(edl) > 0);
        assertTrue(Files.size(json) > 0);
        assertTrue(Files.size(xml) > 0);
        assertEquals("dummy-video-bytes", Files.readString(video));
    }
}
