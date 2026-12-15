package io.github.taylan1477.massvideocutter.core.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Client for searching anime series metadata from AniList (GraphQL) and MyAnimeList (v2 REST API).
 */
public class AnimeMetadataClient {

    private static final Logger logger = LoggerFactory.getLogger(AnimeMetadataClient.class);

    public static final String DEFAULT_ANILIST_URL = "https://graphql.anilist.co";
    public static final String DEFAULT_MAL_BASE_URL = "https://api.myanimelist.net/v2";

    private static final String MAL_CLIENT_ID_ENV = "MAL_CLIENT_ID";
    private static final String MAL_CLIENT_ID_HEADER = "X-MAL-CLIENT-ID";
    private static final String MAL_FIELDS = "num_episodes,synopsis,main_picture,alternative_titles,start_date,num_list_users";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private static final String ANILIST_SEARCH_QUERY = """
            query ($search: String, $perPage: Int) {
              Page(page: 1, perPage: $perPage) {
                media(search: $search, type: ANIME, sort: [SEARCH_MATCH, POPULARITY_DESC]) {
                  id
                  idMal
                  popularity
                  seasonYear
                  startDate {
                    year
                  }
                  title {
                    english
                    romaji
                  }
                  episodes
                  description(asHtml: false)
                  coverImage {
                    large
                    medium
                  }
                }
              }
            }
            """;

    private final String anilistUrl;
    private final String malBaseUrl;
    private final String malClientId;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    /**
     * Creates a client targeting the production AniList and MyAnimeList endpoints,
     * reading {@code malClientId} from {@link AppSettings} first and falling back to
     * the {@code MAL_CLIENT_ID} environment variable.
     */
    public AnimeMetadataClient() {
        this(DEFAULT_ANILIST_URL, DEFAULT_MAL_BASE_URL, resolveMalClientId());
    }

    private static String resolveMalClientId() {
        String configured = AppSettings.getInstance().getMalClientId();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        return System.getenv(MAL_CLIENT_ID_ENV);
    }

    /**
     * Creates a client with explicit endpoint URLs and MAL client ID for deterministic testing.
     *
     * @param anilistUrl  AniList GraphQL endpoint URL
     * @param malBaseUrl  MyAnimeList API v2 base URL
     * @param malClientId MyAnimeList application client ID (nullable/blank to disable MAL queries)
     */
    public AnimeMetadataClient(String anilistUrl, String malBaseUrl, String malClientId) {
        this(
                anilistUrl,
                malBaseUrl,
                malClientId,
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build(),
                new ObjectMapper()
        );
    }

    AnimeMetadataClient(
            String anilistUrl,
            String malBaseUrl,
            String malClientId,
            HttpClient httpClient,
            ObjectMapper objectMapper
    ) {
        this.anilistUrl = normalizeUrl(anilistUrl, DEFAULT_ANILIST_URL);
        this.malBaseUrl = stripTrailingSlash(normalizeUrl(malBaseUrl, DEFAULT_MAL_BASE_URL));
        this.malClientId = malClientId;
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    /**
     * Searches AniList via GraphQL {@code media(search: $search, type: ANIME)}.
     *
     * @param query search text
     * @param limit maximum number of results to request
     * @return matching metadata entries, or an empty list on error/no match
     */
    public List<SeriesMetadata> searchAniList(String query, int limit) {
        if (query == null || query.isBlank() || limit <= 0) {
            return List.of();
        }

        int effectiveLimit = Math.min(limit, 50);
        try {
            Map<String, Object> variables = new LinkedHashMap<>();
            variables.put("search", query.trim());
            variables.put("perPage", effectiveLimit);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("query", ANILIST_SEARCH_QUERY);
            payload.put("variables", variables);

            String requestBody = objectMapper.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(anilistUrl))
                    .timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                logger.warn("AniList search returned HTTP {} for query '{}'", response.statusCode(), query);
                return List.of();
            }

            return parseAniListResponse(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("AniList search interrupted for query '{}'", query, e);
            return List.of();
        } catch (IOException | IllegalArgumentException e) {
            logger.warn("AniList search failed for query '{}': {}", query, e.getMessage());
            return List.of();
        }
    }

    /**
     * Searches MyAnimeList v2 REST API using the configured {@code malClientId}.
     *
     * @param query search text
     * @param limit maximum number of results to request
     * @return matching metadata entries, or an empty list if client ID is missing or an error occurs
     */
    public List<SeriesMetadata> searchMal(String query, int limit) {
        if (query == null || query.isBlank() || limit <= 0 || !hasMalClientId()) {
            return List.of();
        }

        int effectiveLimit = Math.min(limit, 100);
        try {
            String encodedQuery = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8);
            String url = malBaseUrl + "/anime?q=" + encodedQuery
                    + "&limit=" + effectiveLimit
                    + "&fields=" + MAL_FIELDS;

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(REQUEST_TIMEOUT)
                    .header(MAL_CLIENT_ID_HEADER, malClientId.trim())
                    .header("Accept", "application/json")
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                logger.warn("MAL search returned HTTP {} for query '{}'", response.statusCode(), query);
                return List.of();
            }

            return parseMalResponse(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("MAL search interrupted for query '{}'", query, e);
            return List.of();
        } catch (IOException | IllegalArgumentException e) {
            logger.warn("MAL search failed for query '{}': {}", query, e.getMessage());
            return List.of();
        }
    }

    /**
     * Queries AniList first (requires no API key), falling back to MyAnimeList if AniList
     * returns no results and a MAL client ID is configured.
     *
     * @param query search text
     * @param limit maximum number of results to request
     * @return matching metadata entries from AniList, or MAL fallback, or an empty list
     */
    public List<SeriesMetadata> searchBest(String query, int limit) {
        List<SeriesMetadata> anilistResults = searchAniList(query, limit);
        if (!anilistResults.isEmpty()) {
            return anilistResults;
        }
        if (hasMalClientId()) {
            return searchMal(query, limit);
        }
        return List.of();
    }

    /**
     * Resolves the MyAnimeList (MAL) ID for an anime title via AniList ({@code idMal})
     * or MyAnimeList fallback.
     *
     * @param query series title to search
     * @return first positive MAL ID found, or empty
     */
    public Optional<Long> resolveMalId(String query) {
        List<SeriesMetadata> results = searchBest(query, 5);
        for (SeriesMetadata entry : results) {
            if (entry.malId() != null && entry.malId() > 0L) {
                return Optional.of(entry.malId());
            }
        }
        return Optional.empty();
    }

    private boolean hasMalClientId() {
        return malClientId != null && !malClientId.isBlank();
    }

    private List<SeriesMetadata> parseAniListResponse(String body) throws IOException {
        if (body == null || body.isBlank()) {
            return List.of();
        }
        JsonNode root = objectMapper.readTree(body);
        JsonNode dataNode = root.path("data");
        if (dataNode.isMissingNode() || dataNode.isNull()) {
            return List.of();
        }

        List<SeriesMetadata> results = new ArrayList<>();
        JsonNode mediaArray = dataNode.path("Page").path("media");
        if (mediaArray.isArray()) {
            for (JsonNode media : mediaArray) {
                SeriesMetadata parsed = parseAniListMediaNode(media);
                if (parsed != null) {
                    results.add(parsed);
                }
            }
            sortByPopularityDescending(results);
            return List.copyOf(results);
        }

        JsonNode singleMedia = dataNode.path("Media");
        if (singleMedia.isObject()) {
            SeriesMetadata parsed = parseAniListMediaNode(singleMedia);
            if (parsed != null) {
                results.add(parsed);
            }
        }
        return List.copyOf(results);
    }

    private static SeriesMetadata parseAniListMediaNode(JsonNode media) {
        if (media == null || !media.isObject()) {
            return null;
        }
        long id = media.path("id").asLong(0L);
        if (id <= 0L) {
            return null;
        }
        Long malId = media.hasNonNull("idMal") && media.get("idMal").asLong(0L) > 0L
                ? media.get("idMal").asLong()
                : null;
        JsonNode titleNode = media.path("title");
        String titleEnglish = nullableText(titleNode.path("english"));
        String titleRomaji = nullableText(titleNode.path("romaji"));
        Integer episodes = media.hasNonNull("episodes") ? media.get("episodes").asInt() : null;
        Integer releaseYear = null;
        if (media.hasNonNull("seasonYear") && media.get("seasonYear").asInt(0) > 0) {
            releaseYear = media.get("seasonYear").asInt();
        } else if (media.path("startDate").hasNonNull("year") && media.path("startDate").get("year").asInt(0) > 0) {
            releaseYear = media.path("startDate").get("year").asInt();
        }
        String description = nullableText(media.path("description"));

        JsonNode coverNode = media.path("coverImage");
        String coverImageUrl = nullableText(coverNode.path("large"));
        if (coverImageUrl == null) {
            coverImageUrl = nullableText(coverNode.path("medium"));
        }

        Integer popularity = media.hasNonNull("popularity") && media.get("popularity").asInt(0) > 0
                ? media.get("popularity").asInt()
                : null;

        return new SeriesMetadata(
                "anilist",
                id,
                titleEnglish,
                titleRomaji,
                episodes,
                description,
                coverImageUrl,
                malId,
                releaseYear,
                popularity
        );
    }

    private List<SeriesMetadata> parseMalResponse(String body) throws IOException {
        if (body == null || body.isBlank()) {
            return List.of();
        }
        JsonNode root = objectMapper.readTree(body);
        JsonNode dataArray = root.path("data");
        if (!dataArray.isArray()) {
            return List.of();
        }

        List<SeriesMetadata> results = new ArrayList<>();
        for (JsonNode entry : dataArray) {
            JsonNode node = entry.path("node");
            if (!node.isObject()) {
                continue;
            }
            long id = node.path("id").asLong(0L);
            if (id <= 0L) {
                continue;
            }
            String titleEnglish = nullableText(node.path("alternative_titles").path("en"));
            String titleRomaji = nullableText(node.path("title"));
            Integer episodes = node.hasNonNull("num_episodes") ? node.get("num_episodes").asInt() : null;
            Integer releaseYear = parseYearPrefix(nullableText(node.path("start_date")));
            String description = nullableText(node.path("synopsis"));

            JsonNode pictureNode = node.path("main_picture");
            String coverImageUrl = nullableText(pictureNode.path("large"));
            if (coverImageUrl == null) {
                coverImageUrl = nullableText(pictureNode.path("medium"));
            }

            Integer popularity = node.hasNonNull("num_list_users") && node.get("num_list_users").asInt(0) > 0
                    ? node.get("num_list_users").asInt()
                    : null;

            results.add(new SeriesMetadata(
                    "mal",
                    id,
                    titleEnglish,
                    titleRomaji,
                    episodes,
                    description,
                    coverImageUrl,
                    id,
                    releaseYear,
                    popularity
            ));
        }
        sortByPopularityDescending(results);
        return List.copyOf(results);
    }

    private static void sortByPopularityDescending(List<SeriesMetadata> results) {
        boolean hasAnyPopularity = false;
        for (SeriesMetadata entry : results) {
            if (entry.popularity() != null) {
                hasAnyPopularity = true;
                break;
            }
        }
        if (!hasAnyPopularity) {
            return;
        }
        results.sort(Comparator.comparing(
                SeriesMetadata::popularity,
                Comparator.nullsLast(Comparator.reverseOrder())
        ));
    }

    private static Integer parseYearPrefix(String dateStr) {
        if (dateStr == null || dateStr.length() < 4) {
            return null;
        }
        try {
            int yr = Integer.parseInt(dateStr.substring(0, 4));
            return yr > 1900 ? yr : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String nullableText(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String text = node.asText();
        return text.isBlank() ? null : text;
    }

    private static String normalizeUrl(String url, String fallback) {
        return (url == null || url.isBlank()) ? fallback : url.trim();
    }

    private static String stripTrailingSlash(String url) {
        String result = url;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
