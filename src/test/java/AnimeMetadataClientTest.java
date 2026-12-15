import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.taylan1477.massvideocutter.core.metadata.AnimeMetadataClient;
import io.github.taylan1477.massvideocutter.core.metadata.SeriesMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnimeMetadataClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private HttpServer server;
    private String baseUrl;

    private final AtomicInteger anilistCalls = new AtomicInteger();
    private final AtomicInteger malCalls = new AtomicInteger();
    private final AtomicReference<String> lastAnilistBody = new AtomicReference<>();
    private final AtomicReference<String> lastMalQuery = new AtomicReference<>();
    private final AtomicReference<String> lastMalClientIdHeader = new AtomicReference<>();

    private volatile int anilistStatus = 200;
    private volatile String anilistResponseBody = "{}";
    private volatile int malStatus = 200;
    private volatile String malResponseBody = "{}";

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/graphql", this::handleAniList);
        server.createContext("/v2/anime", this::handleMal);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void searchAniListParsesResultsAndBestTitle() throws Exception {
        anilistResponseBody = """
                {
                  "data": {
                    "Page": {
                      "media": [
                        {
                          "id": 16498,
                          "title": {
                            "english": "Attack on Titan",
                            "romaji": "Shingeki no Kyojin"
                          },
                          "episodes": 25,
                          "description": "Humanity lives inside cities surrounded by enormous walls.",
                          "coverImage": {
                            "large": "https://img.example/aot-large.jpg",
                            "medium": "https://img.example/aot-med.jpg"
                          }
                        },
                        {
                          "id": 20,
                          "title": {
                            "english": null,
                            "romaji": "NARUTO"
                          },
                          "episodes": 220,
                          "description": null,
                          "coverImage": {
                            "large": null,
                            "medium": "https://img.example/naruto-med.jpg"
                          }
                        }
                      ]
                    }
                  }
                }
                """;

        AnimeMetadataClient client = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                null
        );

        List<SeriesMetadata> results = client.searchAniList("Attack on Titan", 5);

        assertEquals(1, anilistCalls.get());
        assertEquals(2, results.size());

        JsonNode sentBody = MAPPER.readTree(lastAnilistBody.get());
        assertTrue(sentBody.path("query").asText().contains("type: ANIME"));
        assertEquals("Attack on Titan", sentBody.path("variables").path("search").asText());
        assertEquals(5, sentBody.path("variables").path("perPage").asInt());

        SeriesMetadata first = results.get(0);
        assertEquals("anilist", first.source());
        assertEquals(16498L, first.externalId());
        assertEquals("Attack on Titan", first.titleEnglish());
        assertEquals("Shingeki no Kyojin", first.titleRomaji());
        assertEquals("Attack on Titan", first.bestTitle());
        assertEquals(25, first.episodes());
        assertEquals("Humanity lives inside cities surrounded by enormous walls.", first.description());
        assertEquals("https://img.example/aot-large.jpg", first.coverImageUrl());

        SeriesMetadata second = results.get(1);
        assertNull(second.titleEnglish());
        assertEquals("NARUTO", second.titleRomaji());
        assertEquals("NARUTO", second.bestTitle());
        assertEquals("https://img.example/naruto-med.jpg", second.coverImageUrl());
    }

    @Test
    void searchMalSendsClientIdHeaderAndParsesResults() {
        malResponseBody = """
                {
                  "data": [
                    {
                      "node": {
                        "id": 9253,
                        "title": "Steins;Gate",
                        "main_picture": {
                          "medium": "https://cdn.example/sg-med.jpg",
                          "large": "https://cdn.example/sg-large.jpg"
                        },
                        "alternative_titles": {
                          "en": "Steins;Gate",
                          "ja": "シュタインズ・ゲート"
                        },
                        "num_episodes": 24,
                        "synopsis": "A group of friends customize their microwave."
                      }
                    }
                  ]
                }
                """;

        AnimeMetadataClient client = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                "test-mal-client-id"
        );

        List<SeriesMetadata> results = client.searchMal("Steins Gate", 3);

        assertEquals(1, malCalls.get());
        assertEquals("test-mal-client-id", lastMalClientIdHeader.get());
        assertNotNull(lastMalQuery.get());
        assertTrue(lastMalQuery.get().contains("q=Steins+Gate"));
        assertTrue(lastMalQuery.get().contains("limit=3"));
        assertTrue(lastMalQuery.get().contains("fields=num_episodes,synopsis,main_picture,alternative_titles"));

        assertEquals(1, results.size());
        SeriesMetadata item = results.get(0);
        assertEquals("mal", item.source());
        assertEquals(9253L, item.externalId());
        assertEquals("Steins;Gate", item.titleEnglish());
        assertEquals("Steins;Gate", item.titleRomaji());
        assertEquals(24, item.episodes());
        assertEquals("A group of friends customize their microwave.", item.description());
        assertEquals("https://cdn.example/sg-large.jpg", item.coverImageUrl());
    }

    @Test
    void searchMalReturnsEmptyWithoutRequestWhenClientIdMissing() {
        AnimeMetadataClient clientNull = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                null
        );
        AnimeMetadataClient clientBlank = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                "   "
        );

        assertTrue(clientNull.searchMal("Frieren", 5).isEmpty());
        assertTrue(clientBlank.searchMal("Frieren", 5).isEmpty());
        assertEquals(0, malCalls.get());
    }

    @Test
    void searchBestPrefersAniListAndDoesNotCallMalWhenPresent() {
        anilistResponseBody = """
                {
                  "data": {
                    "Page": {
                      "media": [
                        {
                          "id": 154587,
                          "title": {
                            "english": "Frieren: Beyond Journey's End",
                            "romaji": "Sousou no Frieren"
                          },
                          "episodes": 28,
                          "description": "An elf mage reflects on mortality.",
                          "coverImage": {
                            "large": "https://img.example/frieren.jpg"
                          }
                        }
                      ]
                    }
                  }
                }
                """;

        AnimeMetadataClient client = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                "test-mal-client-id"
        );

        List<SeriesMetadata> results = client.searchBest("Frieren", 5);

        assertEquals(1, results.size());
        assertEquals("anilist", results.get(0).source());
        assertEquals(1, anilistCalls.get());
        assertEquals(0, malCalls.get());
    }

    @Test
    void searchBestFallsBackToMalWhenAniListEmptyAndMalKeyConfigured() {
        anilistResponseBody = """
                {
                  "data": {
                    "Page": {
                      "media": []
                    }
                  }
                }
                """;
        malResponseBody = """
                {
                  "data": [
                    {
                      "node": {
                        "id": 1,
                        "title": "Cowboy Bebop",
                        "alternative_titles": { "en": "" },
                        "num_episodes": 26,
                        "synopsis": "Space bounty hunters."
                      }
                    }
                  ]
                }
                """;

        AnimeMetadataClient client = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                "test-mal-client-id"
        );

        List<SeriesMetadata> results = client.searchBest("Cowboy Bebop", 5);

        assertEquals(1, anilistCalls.get());
        assertEquals(1, malCalls.get());
        assertEquals(1, results.size());
        assertEquals("mal", results.get(0).source());
        assertNull(results.get(0).titleEnglish());
        assertEquals("Cowboy Bebop", results.get(0).bestTitle());
    }

    @Test
    void gracefulEmptyOnHttp500AndMissingFallbackKey() {
        anilistStatus = 500;
        anilistResponseBody = "{\"error\":\"Internal Server Error\"}";
        malStatus = 500;
        malResponseBody = "{\"error\":\"Internal Server Error\"}";

        AnimeMetadataClient noMalKeyClient = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                null
        );
        assertTrue(noMalKeyClient.searchBest("Bleach", 5).isEmpty());
        assertEquals(1, anilistCalls.get());
        assertEquals(0, malCalls.get());

        AnimeMetadataClient withMalKeyClient = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                "test-mal-client-id"
        );
        assertTrue(withMalKeyClient.searchAniList("Bleach", 5).isEmpty());
        assertTrue(withMalKeyClient.searchMal("Bleach", 5).isEmpty());
        assertTrue(withMalKeyClient.searchBest("Bleach", 5).isEmpty());
    }

    @Test
    void parsesReleaseYearAndFormatsVersionedTitlesWithoutDuplicatingYear() {
        anilistResponseBody = """
                {
                  "data": {
                    "Page": {
                      "media": [
                        {
                          "id": 136,
                          "idMal": 136,
                          "seasonYear": 1999,
                          "startDate": { "year": 1999 },
                          "title": { "english": "Hunter x Hunter", "romaji": "HUNTER×HUNTER" },
                          "episodes": 62
                        },
                        {
                          "id": 11061,
                          "idMal": 11061,
                          "seasonYear": null,
                          "startDate": { "year": 2011 },
                          "title": { "english": "Hunter x Hunter (2011)", "romaji": "HUNTER×HUNTER (2011)" },
                          "episodes": 148
                        }
                      ]
                    }
                  }
                }
                """;
        malResponseBody = """
                {
                  "data": [
                    {
                      "node": {
                        "id": 11061,
                        "title": "Hunter x Hunter (2011)",
                        "alternative_titles": { "en": "Hunter x Hunter" },
                        "num_episodes": 148,
                        "start_date": "2011-10-02",
                        "synopsis": "Remake."
                      }
                    }
                  ]
                }
                """;

        AnimeMetadataClient client = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                "test-mal-client-id"
        );

        List<SeriesMetadata> aniResults = client.searchAniList("Hunter x Hunter", 8);
        assertEquals(2, aniResults.size());
        assertEquals(1999, aniResults.get(0).releaseYear());
        assertEquals("Hunter x Hunter (1999)", aniResults.get(0).titledWithVersion());
        assertTrue(aniResults.get(0).pickerLabel().contains("Hunter x Hunter (1999)"));
        assertTrue(aniResults.get(0).pickerLabel().contains("62 eps"));

        assertEquals(2011, aniResults.get(1).releaseYear());
        assertEquals("Hunter x Hunter (2011)", aniResults.get(1).titledWithVersion());

        List<SeriesMetadata> malResults = client.searchMal("Hunter x Hunter", 5);
        assertEquals(1, malResults.size());
        assertEquals(2011, malResults.get(0).releaseYear());
        assertEquals("Hunter x Hunter (2011)", malResults.get(0).titledWithVersion());
    }

    @Test
    void sortsResultsByPopularityDescendingForAniListAndMal() {
        anilistResponseBody = """
                {
                  "data": {
                    "Page": {
                      "media": [
                        {
                          "id": 136,
                          "idMal": 136,
                          "popularity": 110000,
                          "seasonYear": 1999,
                          "title": { "english": "Hunter x Hunter", "romaji": "HUNTER×HUNTER" },
                          "episodes": 62
                        },
                        {
                          "id": 138,
                          "idMal": 138,
                          "popularity": 45000,
                          "seasonYear": 2003,
                          "title": { "english": null, "romaji": "HUNTER×HUNTER: Greed Island" },
                          "episodes": 8
                        },
                        {
                          "id": 11061,
                          "idMal": 11061,
                          "popularity": 750000,
                          "seasonYear": 2011,
                          "title": { "english": "Hunter x Hunter (2011)", "romaji": "HUNTER×HUNTER (2011)" },
                          "episodes": 148
                        }
                      ]
                    }
                  }
                }
                """;
        malResponseBody = """
                {
                  "data": [
                    {
                      "node": {
                        "id": 136,
                        "title": "Hunter x Hunter",
                        "alternative_titles": { "en": "Hunter x Hunter" },
                        "num_episodes": 62,
                        "start_date": "1999-10-16",
                        "num_list_users": 250000
                      }
                    },
                    {
                      "node": {
                        "id": 11061,
                        "title": "Hunter x Hunter (2011)",
                        "alternative_titles": { "en": "Hunter x Hunter" },
                        "num_episodes": 148,
                        "start_date": "2011-10-02",
                        "num_list_users": 2900000
                      }
                    }
                  ]
                }
                """;

        AnimeMetadataClient client = new AnimeMetadataClient(
                baseUrl + "/graphql",
                baseUrl + "/v2",
                "test-mal-client-id"
        );

        List<SeriesMetadata> aniResults = client.searchAniList("Hunter x Hunter", 10);
        assertEquals(3, aniResults.size());
        assertEquals(11061L, aniResults.get(0).externalId());
        assertEquals(750000, aniResults.get(0).popularity());
        assertEquals(136L, aniResults.get(1).externalId());
        assertEquals(138L, aniResults.get(2).externalId());

        List<SeriesMetadata> malResults = client.searchMal("Hunter x Hunter", 10);
        assertEquals(2, malResults.size());
        assertEquals(11061L, malResults.get(0).externalId());
        assertEquals(2900000, malResults.get(0).popularity());
        assertEquals(136L, malResults.get(1).externalId());
    }

    private void handleAniList(HttpExchange exchange) throws IOException {
        anilistCalls.incrementAndGet();
        try (InputStream is = exchange.getRequestBody()) {
            lastAnilistBody.set(new String(is.readAllBytes(), StandardCharsets.UTF_8));
        }
        sendJson(exchange, anilistStatus, anilistResponseBody);
    }

    private void handleMal(HttpExchange exchange) throws IOException {
        malCalls.incrementAndGet();
        lastMalQuery.set(exchange.getRequestURI().getRawQuery());
        lastMalClientIdHeader.set(exchange.getRequestHeaders().getFirst("X-MAL-CLIENT-ID"));
        sendJson(exchange, malStatus, malResponseBody);
    }

    private static void sendJson(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
