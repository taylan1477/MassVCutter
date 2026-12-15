import com.sun.net.httpserver.HttpServer;
import io.github.taylan1477.massvideocutter.core.trimdb.RankProgressHelper;
import io.github.taylan1477.massvideocutter.core.trimdb.RankProgressHelper.RankProgress;
import io.github.taylan1477.massvideocutter.core.trimdb.RecipeEpisodeMerger;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient.LeaderboardEntry;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient.PublicProfile;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient.UserProfile;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ProfileAndLeaderboardTest {

    @Test
    void computeProgress_coversAllFiveRankTiersAndProgressBoundaries() {
        RankProgress novice0 = RankProgressHelper.computeProgress(0);
        assertEquals("Novice Cutter", novice0.currentRank());
        assertEquals("Episode Hunter", novice0.nextRank());
        assertEquals(0.0, novice0.progressRatio(), 0.001);

        RankProgress novice99 = RankProgressHelper.computeProgress(99);
        assertEquals("Novice Cutter", novice99.currentRank());
        assertEquals(0.99, novice99.progressRatio(), 0.001);

        RankProgress hunter = RankProgressHelper.computeProgress(300);
        assertEquals("Episode Hunter", hunter.currentRank());
        assertEquals("Series Curator", hunter.nextRank());
        assertEquals(0.5, hunter.progressRatio(), 0.001);

        RankProgress curator = RankProgressHelper.computeProgress(500);
        assertEquals("Series Curator", curator.currentRank());
        assertEquals("Archive Master", curator.nextRank());
        assertEquals(0.0, curator.progressRatio(), 0.001);

        RankProgress master = RankProgressHelper.computeProgress(3250);
        assertEquals("Archive Master", master.currentRank());
        assertEquals("TrimDB Legend", master.nextRank());
        assertEquals(0.5, master.progressRatio(), 0.001);

        RankProgress legend = RankProgressHelper.computeProgress(8000);
        assertEquals("TrimDB Legend", legend.currentRank());
        assertNull(legend.nextRank());
        assertEquals(1.0, legend.progressRatio(), 0.001);
    }

    @Test
    void computeInitialsFormatDurationAndValidateProfileEdit_behaveCorrectly() {
        assertEquals("TÖ", RankProgressHelper.computeInitials("Taylan Özgür Özdemir"));
        assertEquals("TA", RankProgressHelper.computeInitials("taycore"));
        assertEquals("?", RankProgressHelper.computeInitials("   "));

        assertEquals("0s", RankProgressHelper.formatSavedDuration(0));
        assertEquals("45s", RankProgressHelper.formatSavedDuration(45.2));
        assertEquals("12.5 min", RankProgressHelper.formatSavedDuration(750.0));
        assertEquals("2.5 hrs", RankProgressHelper.formatSavedDuration(9000.0));

        assertTrue(RankProgressHelper.validateProfileEdit("", "bio", "", "").isPresent());
        assertTrue(RankProgressHelper.validateProfileEdit("User", "bio", "http://insecure.png", "").isPresent());
        assertTrue(RankProgressHelper.validateProfileEdit("User", "bio", "https://evil.example/tracker.png", "").isPresent());
        assertTrue(RankProgressHelper.validateProfileEdit("User", "x".repeat(501), "", "").isPresent());
        assertTrue(RankProgressHelper.validateProfileEdit("User", "bio", "", "t".repeat(81)).isPresent());
        assertTrue(RankProgressHelper.validateProfileEdit("Taylan", "Anime fan", "/api/users/42/avatar?v=123", "Archivist").isEmpty());
        assertTrue(RankProgressHelper.validateProfileEdit("Taylan", "Anime fan", "https://lh3.googleusercontent.com/a/avatar", "Archivist").isEmpty());
    }

    @Test
    void trimDbApiClient_handlesPublicProfileUpdateDeleteAndLeaderboards() throws Exception {
        AtomicReference<String> receivedPutAuth = new AtomicReference<>();
        AtomicReference<String> receivedPutBody = new AtomicReference<>();
        AtomicReference<String> receivedRecipePutAuth = new AtomicReference<>();
        AtomicReference<String> receivedRecipePutBody = new AtomicReference<>();
        AtomicReference<String> receivedDeleteAuth = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/api/users/42", exchange -> {
            String json = """
                    {
                      "id": 42,
                      "displayName": "Taylan",
                      "avatarUrl": "https://example.com/avatar.png",
                      "bio": "Lossless anime trims",
                      "rank": "Series Curator",
                      "customTitle": "Mecha Fan",
                      "score": 680,
                      "recipeCount": 5,
                      "totalDownloads": 32,
                      "totalVideosTrimmed": 40,
                      "totalSecondsSaved": 7200.0,
                      "recipes": [
                        {
                          "id": 101,
                          "series": "Ghost in the Shell SAC",
                          "description": "OP+ED",
                          "version": 2,
                          "episodeCount": 26,
                          "downloadCount": 18,
                          "averageRating": 4.8,
                          "ratingCount": 4
                        }
                      ]
                    }
                    """;
            byte[] resp = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });

        server.createContext("/api/users/me", exchange -> {
            receivedPutAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            receivedPutBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (receivedPutBody.get().contains("\"displayName\" : \"Bad\"")
                    || receivedPutBody.get().contains("\"displayName\":\"Bad\"")) {
                byte[] err = "{\"error\":\"VALIDATION_ERROR\",\"message\":\"Invalid avatarUrl\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(400, err.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(err); }
                return;
            }
            byte[] resp = "{\"id\":42,\"email\":\"t@example.com\",\"displayName\":\"TaylanUpdated\",\"avatarUrl\":\"https://example.com/new.png\",\"role\":\"USER\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });

        server.createContext("/api/recipes/101", exchange -> {
            if ("PUT".equals(exchange.getRequestMethod())) {
                receivedRecipePutAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                receivedRecipePutBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] resp = """
                        {
                          "id": 101,
                          "version": 2,
                          "series": "Hunter x Hunter (2011)",
                          "description": "Updated",
                          "contributor": "Taylan",
                          "episodeCount": 2,
                          "episodes": [
                            {"ep": 1, "duration": 1420.0, "introStart": 10.0, "introEnd": 95.0},
                            {"ep": 16, "duration": 1425.0, "introStart": 12.0, "introEnd": 100.0}
                          ]
                        }
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod())) {
                receivedDeleteAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });

        server.createContext("/api/recipes/999", exchange -> {
            if ("DELETE".equals(exchange.getRequestMethod())) {
                byte[] err = "{\"message\":\"Forbidden\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(403, err.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(err); }
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });

        server.createContext("/api/leaderboard/creators", exchange -> {
            byte[] resp = """
                    [
                      {
                        "position": 1,
                        "userId": 42,
                        "displayName": "Taylan",
                        "avatarUrl": "https://example.com/avatar.png",
                        "rank": "Series Curator",
                        "score": 680,
                        "primaryMetric": 5,
                        "secondaryMetric": 32.0
                      }
                    ]
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });

        server.createContext("/api/leaderboard/trimmers", exchange -> {
            byte[] resp = """
                    [
                      {
                        "position": 1,
                        "userId": 7,
                        "displayName": "SpeedCutter",
                        "avatarUrl": null,
                        "rank": "Archive Master",
                        "score": 1800,
                        "primaryMetric": 120,
                        "secondaryMetric": 10800.0
                      }
                    ]
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });

        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            TrimDbApiClient client = new TrimDbApiClient(baseUrl, "jwt-abc");

            PublicProfile profile = client.getPublicProfile(42L);
            assertNotNull(profile);
            assertEquals("Taylan", profile.displayName());
            assertEquals("Series Curator", profile.rank());
            assertEquals("Mecha Fan", profile.customTitle());
            assertEquals(1, profile.recipes().size());
            assertEquals("Ghost in the Shell SAC", profile.recipes().get(0).series());

            UserProfile updated = client.updateMyProfile("TaylanUpdated", "New bio", "https://example.com/new.png", "Archivist");
            assertEquals("Bearer jwt-abc", receivedPutAuth.get());
            assertTrue(receivedPutBody.get().contains("TaylanUpdated"));
            assertEquals("TaylanUpdated", updated.displayName());

            IOException badEx = assertThrows(IOException.class,
                    () -> client.updateMyProfile("Bad", "", "", ""));
            assertTrue(badEx.getMessage().contains("Invalid avatarUrl"));

            TrimRecipe toUpdate = new TrimRecipe();
            toUpdate.setSeries("Hunter x Hunter (2011)");
            toUpdate.setDescription("Updated");
            EpisodeTrim ep1 = new EpisodeTrim(1, 1420.0);
            ep1.setIntroStart(10.0);
            ep1.setIntroEnd(95.0);
            EpisodeTrim ep16 = new EpisodeTrim(16, 1425.0);
            ep16.setIntroStart(12.0);
            ep16.setIntroEnd(100.0);
            toUpdate.setEpisodes(List.of(ep1, ep16));

            TrimRecipe updatedRecipe = client.updateRecipe(101L, toUpdate, "Added ep 16");
            assertEquals("Bearer jwt-abc", receivedRecipePutAuth.get());
            assertTrue(receivedRecipePutBody.get().contains("Added ep 16"));
            assertNotNull(updatedRecipe);
            assertEquals(2, updatedRecipe.getVersion());
            assertEquals(2, updatedRecipe.getEpisodeCount());

            assertTrue(client.deleteRecipe(101L));
            assertEquals("Bearer jwt-abc", receivedDeleteAuth.get());
            assertThrows(IOException.class, () -> client.deleteRecipe(999L));

            // SSRF check: fetchSafeAvatarBytes blocks untrusted third-party HTTPS domains
            assertNull(client.fetchSafeAvatarBytes("https://evil.example/ssrf.png"));
            assertNull(client.fetchSafeAvatarBytes("https://127.0.0.1:8081/secret.png"));

            List<LeaderboardEntry> creators = client.getTopCreators(20);
            assertEquals(1, creators.size());
            assertEquals("Taylan", creators.get(0).displayName());
            assertEquals(5L, creators.get(0).primaryMetric());

            List<LeaderboardEntry> trimmers = client.getTopTrimmers(20);
            assertEquals(1, trimmers.size());
            assertEquals("SpeedCutter", trimmers.get(0).displayName());
            assertEquals(10800.0, trimmers.get(0).secondaryMetric(), 0.01);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void recipeEpisodeMerger_mergesOverridesAndSortsAscending() {
        EpisodeTrim existingEp1 = new EpisodeTrim(1, 1400.0);
        existingEp1.setIntroStart(10.0);
        existingEp1.setIntroEnd(90.0);
        EpisodeTrim existingEp16 = new EpisodeTrim(16, 1425.0);
        existingEp16.setIntroStart(12.0);
        existingEp16.setIntroEnd(100.0);

        EpisodeTrim incomingEp1Override = new EpisodeTrim(1, 1400.0);
        incomingEp1Override.setIntroStart(12.0);
        incomingEp1Override.setIntroEnd(102.0);
        EpisodeTrim incomingEp2 = new EpisodeTrim(2, 1410.0);

        List<EpisodeTrim> merged = RecipeEpisodeMerger.mergeEpisodes(
                List.of(existingEp16, existingEp1),
                List.of(incomingEp1Override, incomingEp2)
        );

        assertEquals(3, merged.size());
        assertEquals(1, merged.get(0).getEp());
        assertEquals(12.0, merged.get(0).getIntroStart());
        assertEquals(102.0, merged.get(0).getIntroEnd());
        assertEquals(2, merged.get(1).getEp());
        assertEquals(16, merged.get(2).getEp());

        assertTrue(RecipeEpisodeMerger.mergeEpisodes(null, null).isEmpty());
    }
}
