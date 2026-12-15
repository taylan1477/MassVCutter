import io.github.taylan1477.massvideocutter.core.AudioAnalyzer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AudioAnalyzerTest {

    @Test
    void parsesValidSilenceDetectStderrSegments() throws Exception {
        String stderr = """
                [silencedetect @ 000001] silence_start: 0.0
                [silencedetect @ 000001] silence_end: 5.25 | silence_duration: 5.25
                [silencedetect @ 000001] silence_start: 1410.5
                [silencedetect @ 000001] silence_end: 1440.0 | silence_duration: 29.5
                """;
        Process process = new Process() {
            @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
            @Override public InputStream getInputStream() { return InputStream.nullInputStream(); }
            @Override public InputStream getErrorStream() { return new ByteArrayInputStream(stderr.getBytes(StandardCharsets.UTF_8)); }
            @Override public int waitFor() { return 0; }
            @Override public boolean waitFor(long timeout, TimeUnit unit) { return true; }
            @Override public int exitValue() { return 0; }
            @Override public void destroy() { }
            @Override public boolean isAlive() { return false; }
        };

        AudioAnalyzer analyzer = new AudioAnalyzer(5_000L);
        List<AudioAnalyzer.SilenceSegment> segments = analyzer.analyzeSilenceFromProcess(process);

        assertEquals(2, segments.size());
        assertEquals(0.0, segments.get(0).start, 0.001);
        assertEquals(5.25, segments.get(0).end, 0.001);
        assertEquals(1410.5, segments.get(1).start, 0.001);
        assertEquals(1440.0, segments.get(1).end, 0.001);
    }

    @Test
    void destroysHangingProcessAndThrowsTimeoutException() {
        AtomicBoolean forciblyDestroyed = new AtomicBoolean(false);
        CountDownLatch destroyedLatch = new CountDownLatch(1);

        InputStream blockingErr = new InputStream() {
            @Override
            public int read() throws IOException {
                try {
                    destroyedLatch.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return -1;
            }
        };

        Process hangingProcess = new Process() {
            @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
            @Override public InputStream getInputStream() { return InputStream.nullInputStream(); }
            @Override public InputStream getErrorStream() { return blockingErr; }
            @Override public int waitFor() { return 1; }
            @Override public boolean waitFor(long timeout, TimeUnit unit) { return forciblyDestroyed.get(); }
            @Override public int exitValue() { return 1; }
            @Override public boolean isAlive() { return !forciblyDestroyed.get(); }
            @Override public void destroy() {
                forciblyDestroyed.set(true);
                destroyedLatch.countDown();
            }
            @Override public Process destroyForcibly() {
                destroy();
                return this;
            }
        };

        AudioAnalyzer analyzer = new AudioAnalyzer(150L);
        assertThrows(TimeoutException.class, () -> analyzer.analyzeSilenceFromProcess(hangingProcess));
        assertTrue(forciblyDestroyed.get());
    }
}
