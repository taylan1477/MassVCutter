import com.sun.net.httpserver.HttpServer;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.metadata.AniSkipClient;
import io.github.taylan1477.massvideocutter.core.metadata.AnimeMetadataClient;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AniSkipClientTest {

    @Test
    void buildSkipTimesUri_formatsQueryWithLocaleUs() {
        URI uri = AniSkipClient.buildSkipTimesUri("https://api.aniskip.com/v2/", 11061L, 1, 1415.981);

        assertEquals(
                "https://api.aniskip.com/v2/skip-times/11061/1?types=op&types=mixed-op&types=ed&types=mixed-ed&episodeLength=1415.981",
                uri.toString()
        );
    }

    @Test
    void parseSkipTimesResponse_andToIntroOutroResult_handlesOpEdAndEdgeCases() {
        String json = """
                {
                  "found": true,
                  "results": [
                    {
                      "interval": { "startTime": 0.0, "endTime": 80.5 },
                      "skipType": "op",
                      "skipId": "skip-op-1",
                      "episodeLength": 1416.0
                    },
                    {
                      "interval": { "startTime": 1320.25, "endTime": 1400.25 },
                      "skipType": "mixed-ed",
                      "skipId": "skip-ed-1",
                      "episodeLength": 1416.0
                    }
                  ]
                }
                """;

        List<AniSkipClient.SkipInterval> intervals = AniSkipClient.parseSkipTimesResponse(json);
        assertEquals(2, intervals.size());

        VolumeAnalyzer.IntroOutroResult result = AniSkipClient.toIntroOutroResult(intervals, 0.0).orElseThrow();
        assertEquals(0.0, result.introStart, 0.01);
        assertEquals(80.5, result.introEnd, 0.01);
        assertEquals(1320.25, result.outroStart, 0.01);
        assertEquals(1400.25, result.outroEnd, 0.01);
        assertEquals(80.5, result.recommendedTrimStart, 0.01);
        assertEquals(1320.25, result.recommendedTrimEnd, 0.01);
        assertEquals(1416.0, result.videoDuration, 0.01);

        // OP-only interval uses fallback duration as trimEnd
        String opOnlyJson = """
                {
                  "found": true,
                  "results": [
                    {
                      "interval": { "startTime": 35.0, "endTime": 125.0 },
                      "skipType": "op",
                      "skipId": "skip-op-2",
                      "episodeLength": 0
                    }
                  ]
                }
                """;
        VolumeAnalyzer.IntroOutroResult opOnly = AniSkipClient.toIntroOutroResult(
                AniSkipClient.parseSkipTimesResponse(opOnlyJson), 1440.0).orElseThrow();
        assertEquals(125.0, opOnly.recommendedTrimStart, 0.01);
        assertEquals(1440.0, opOnly.recommendedTrimEnd, 0.01);

        assertTrue(AniSkipClient.parseSkipTimesResponse("{\"found\":false,\"results\":[]}").isEmpty());
        assertTrue(AniSkipClient.parseSkipTimesResponse("{invalid-json").isEmpty());
    }

    @Test
    void inferSeriesNameFromFilename_cleansRealAnimeFilenames() {
        assertEquals("Hunter x Hunter", AniSkipClient.inferSeriesNameFromFilename("Hunter x Hunter - S01E001.mkv"));
        assertEquals("Ghost in the Shell SAC", AniSkipClient.inferSeriesNameFromFilename("Ghost in the Shell SAC 50. Bölüm.mkv"));
        assertEquals("One Piece", AniSkipClient.inferSeriesNameFromFilename("[Judas] One Piece - 1015 [1080p].mkv"));
        assertEquals("Steins;Gate", AniSkipClient.inferSeriesNameFromFilename("Steins;Gate - Ep 05 [720p].mkv"));
    }

    @Test
    void detectEpisode_resolvesMalIdViaAniListAndCachesAcrossEpisodes() throws Exception {
        AtomicInteger anilistHits = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);

        server.createContext("/graphql", exchange -> {
            anilistHits.incrementAndGet();
            byte[] resp = """
                    {
                      "data": {
                        "Page": {
                          "media": [
                            {
                              "id": 11061,
                              "idMal": 11061,
                              "title": { "english": "Hunter x Hunter (2011)", "romaji": "Hunter x Hunter" },
                              "episodes": 148
                            }
                          ]
                        }
                      }
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });

        server.createContext("/v2/skip-times/11061/1", exchange -> {
            byte[] resp = """
                    {
                      "found": true,
                      "results": [
                        { "interval": { "startTime": 0.0, "endTime": 80.0 }, "skipType": "op", "skipId": "1", "episodeLength": 1416.0 },
                        { "interval": { "startTime": 1320.0, "endTime": 1400.0 }, "skipType": "ed", "skipId": "2", "episodeLength": 1416.0 }
                      ]
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });

        server.createContext("/v2/skip-times/11061/2", exchange -> {
            byte[] resp = """
                    {
                      "found": true,
                      "results": [
                        { "interval": { "startTime": 42.0, "endTime": 132.0 }, "skipType": "op", "skipId": "3", "episodeLength": 1416.0 }
                      ]
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });

        server.createContext("/v2/skip-times/11061/999", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });

        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            AnimeMetadataClient metaClient = new AnimeMetadataClient(baseUrl + "/graphql", baseUrl + "/mal", "");
            AniSkipClient skipClient = new AniSkipClient(baseUrl + "/v2", metaClient);

            VolumeAnalyzer.IntroOutroResult ep1 = skipClient.detectEpisode("Hunter x Hunter", 1, 1416.0).orElseThrow();
            assertEquals(80.0, ep1.recommendedTrimStart, 0.01);
            assertEquals(1320.0, ep1.recommendedTrimEnd, 0.01);

            VolumeAnalyzer.IntroOutroResult ep2 = skipClient.detectEpisode("Hunter x Hunter", 2, 1416.0).orElseThrow();
            assertEquals(132.0, ep2.recommendedTrimStart, 0.01);
            assertEquals(1416.0, ep2.recommendedTrimEnd, 0.01);

            // Second call must reuse cached MAL ID
            assertEquals(1, anilistHits.get());

            // Numeric MAL ID directly skips AniList lookup and handles 404 cleanly
            Optional<VolumeAnalyzer.IntroOutroResult> missing = skipClient.detectEpisode("11061", 999, 1416.0);
            assertTrue(missing.isEmpty());
            assertEquals(1, anilistHits.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void toIntroOutroResult_ignoresCorruptOutroInFirstHalfOfEpisode() {
        String corruptEdJson = """
                {
                  "found": true,
                  "results": [
                    {
                      "interval": { "startTime": 37.483, "endTime": 127.483 },
                      "skipType": "op",
                      "skipId": "real-op",
                      "episodeLength": 1417.291
                    },
                    {
                      "interval": { "startTime": 2.948, "endTime": 92.948 },
                      "skipType": "ed",
                      "skipId": "troll-ed",
                      "episodeLength": 1428.469
                    }
                  ]
                }
                """;

        List<AniSkipClient.SkipInterval> intervals = AniSkipClient.parseSkipTimesResponse(corruptEdJson);
        VolumeAnalyzer.IntroOutroResult result = AniSkipClient.toIntroOutroResult(intervals, 1417.3).orElseThrow();

        assertEquals(37.483, result.introStart, 0.01);
        assertEquals(127.483, result.introEnd, 0.01);
        assertEquals(0.0, result.outroStart, 0.01);
        assertEquals(127.483, result.recommendedTrimStart, 0.01);
        assertEquals(1417.3, result.recommendedTrimEnd, 0.01);
    }

    @Test
    void fetchSkipTimes_fallsBackToZeroEpisodeLengthToFillMissingOutro() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v2/skip-times/11061/1", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String body;
            if (query != null && query.contains("episodeLength=0") && !query.contains("episodeLength=0.")) {
                body = """
                        {
                          "found": true,
                          "results": [
                            { "interval": { "startTime": 0.0, "endTime": 81.1 }, "skipType": "op", "skipId": "op1", "episodeLength": 1417.16 },
                            { "interval": { "startTime": 1266.29, "endTime": 1343.24 }, "skipType": "ed", "skipId": "ed1", "episodeLength": 1357.64 }
                          ]
                        }
                        """;
            } else {
                body = """
                        {
                          "found": true,
                          "results": [
                            { "interval": { "startTime": 0.0, "endTime": 81.1 }, "skipType": "op", "skipId": "op1", "episodeLength": 1417.16 }
                          ]
                        }
                        """;
            }
            byte[] resp = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            AniSkipClient skipClient = new AniSkipClient(baseUrl + "/v2", new AnimeMetadataClient());

            List<AniSkipClient.SkipInterval> merged = skipClient.fetchSkipTimes(11061L, 1, 1415.981);
            VolumeAnalyzer.IntroOutroResult result = AniSkipClient.toIntroOutroResult(merged, 1415.981).orElseThrow();

            assertEquals(81.1, result.recommendedTrimStart, 0.01);
            assertEquals(1266.29, result.recommendedTrimEnd, 0.01);
        } finally {
            server.stop(0);
        }
    }
}
