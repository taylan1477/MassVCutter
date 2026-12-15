import io.github.taylan1477.massvideocutter.util.AppSettings;
import io.github.taylan1477.massvideocutter.util.FFmpegBinaryLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FFmpegBinaryLoaderTest {

    @AfterEach
    void resetCache() {
        FFmpegBinaryLoader.invalidateCache();
    }

    @Test
    void resolve_prefersExplicitFileAndSiblingFfprobeOverBundledAndPath(@TempDir Path tempDir) throws Exception {
        Path explicitDir = Files.createDirectories(tempDir.resolve("custom"));
        Path explicitFfmpeg = createExec(explicitDir.resolve("ffmpeg.exe"));
        Path explicitFfprobe = createExec(explicitDir.resolve("ffprobe.exe"));

        Path bundledDir = Files.createDirectories(tempDir.resolve("bundled/app/bin"));
        createExec(bundledDir.resolve("ffmpeg.exe"));
        createExec(bundledDir.resolve("ffprobe.exe"));

        Path pathDir = Files.createDirectories(tempDir.resolve("syspath"));
        createExec(pathDir.resolve("ffmpeg.exe"));
        createExec(pathDir.resolve("ffprobe.exe"));

        // Quoted file path should be normalized and take highest priority
        var resFile = invokeResolve("\"" + explicitFfmpeg + "\"", List.of(bundledDir), List.of(pathDir), true);
        assertEquals(explicitFfmpeg.toAbsolutePath().normalize().toString(), resFile.get("ffmpeg"));
        assertEquals(explicitFfprobe.toAbsolutePath().normalize().toString(), resFile.get("ffprobe"));

        // Explicit directory path also resolves both binaries
        var resDir = invokeResolve(explicitDir.toString(), List.of(bundledDir), List.of(pathDir), true);
        assertEquals(explicitFfmpeg.toAbsolutePath().normalize().toString(), resDir.get("ffmpeg"));
        assertEquals(explicitFfprobe.toAbsolutePath().normalize().toString(), resDir.get("ffprobe"));
    }

    @Test
    void resolve_fallsBackFromMissingExplicitToBundledThenPathThenBareCommand(@TempDir Path tempDir) throws Exception {
        Path bundledDir = Files.createDirectories(tempDir.resolve("app/bin"));
        Path bundledFfmpeg = createExec(bundledDir.resolve("ffmpeg.exe"));
        Path bundledFfprobe = createExec(bundledDir.resolve("ffprobe.exe"));

        Path pathDir = Files.createDirectories(tempDir.resolve("syspath"));
        Path pathFfmpeg = createExec(pathDir.resolve("ffmpeg.exe"));
        Path pathFfprobe = createExec(pathDir.resolve("ffprobe.exe"));

        // Missing explicit path -> falls back cleanly to bundled app/bin
        var fromBundled = invokeResolve(tempDir.resolve("nonexistent/ffmpeg.exe").toString(),
                List.of(bundledDir), List.of(pathDir), true);
        assertEquals(bundledFfmpeg.toAbsolutePath().normalize().toString(), fromBundled.get("ffmpeg"));
        assertEquals(bundledFfprobe.toAbsolutePath().normalize().toString(), fromBundled.get("ffprobe"));

        // Empty bundled dirs -> falls back to system PATH
        var fromPath = invokeResolve("", List.of(), List.of(pathDir), true);
        assertEquals(pathFfmpeg.toAbsolutePath().normalize().toString(), fromPath.get("ffmpeg"));
        assertEquals(pathFfprobe.toAbsolutePath().normalize().toString(), fromPath.get("ffprobe"));

        // Verify user.dir (CWD) is NOT included in runtime bundled binary discovery
        var discoverMethod = FFmpegBinaryLoader.class.getDeclaredMethod("discoverBundledBinDirs");
        discoverMethod.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<Path> discovered = (List<Path>) discoverMethod.invoke(null);
        Path cwdBin = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize().resolve("bin");
        assertFalse(discovered.contains(cwdBin), "CWD bin dir must never be trusted automatically");

        // Nothing anywhere -> returns bare "ffmpeg" / "ffprobe"
        var bare = invokeResolve("", List.of(), List.of(), true);
        assertEquals("ffmpeg", bare.get("ffmpeg"));
        assertEquals("ffprobe", bare.get("ffprobe"));
    }

    @Test
    void resolve_handlesUnixBinaryNamesAndAppSettingsInvalidation(@TempDir Path tempDir) throws Exception {
        Path unixBin = Files.createDirectories(tempDir.resolve("unix/bin"));
        Path unixFfmpeg = createExec(unixBin.resolve("ffmpeg"));
        Path unixFfprobe = createExec(unixBin.resolve("ffprobe"));

        var unixRes = invokeResolve("", List.of(unixBin), List.of(), false);
        assertEquals(unixFfmpeg.toAbsolutePath().normalize().toString(), unixRes.get("ffmpeg"));
        assertEquals(unixFfprobe.toAbsolutePath().normalize().toString(), unixRes.get("ffprobe"));

        String prev = AppSettings.getInstance().getFfmpegPath();
        try {
            AppSettings.getInstance().setFfmpegPath(unixFfmpeg.toString());
            // Changing settings must not throw and must invalidate cache cleanly
            assertNotNull(FFmpegBinaryLoader.getFfmpegPath());
            assertNotNull(FFmpegBinaryLoader.getFfprobePath());
        } finally {
            AppSettings.getInstance().setFfmpegPath(prev);
        }
    }

    private static Path createExec(Path path) throws Exception {
        Files.writeString(path, "stub");
        path.toFile().setExecutable(true);
        return path;
    }

    private static java.util.Map<String, String> invokeResolve(
            String configured,
            List<Path> bundledDirs,
            List<Path> sysDirs,
            boolean isWindows) throws Exception {
        var method = FFmpegBinaryLoader.class.getDeclaredMethod(
                "resolve", String.class, List.class, List.class, boolean.class);
        method.setAccessible(true);
        Object resolved = method.invoke(null, configured, bundledDirs, sysDirs, isWindows);
        var ffmpegMethod = resolved.getClass().getDeclaredMethod("ffmpegPath");
        var ffprobeMethod = resolved.getClass().getDeclaredMethod("ffprobePath");
        return java.util.Map.of(
                "ffmpeg", (String) ffmpegMethod.invoke(resolved),
                "ffprobe", (String) ffprobeMethod.invoke(resolved)
        );
    }
}
