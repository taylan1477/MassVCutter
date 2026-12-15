package io.github.taylan1477.massvideocutter.core.trimdb;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import io.github.taylan1477.massvideocutter.util.AppVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * HTTP client for communicating with the TrimDB REST API.
 */
public class TrimDbApiClient {

    private static final Logger logger = LoggerFactory.getLogger(TrimDbApiClient.class);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(65);

    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private String baseUrl;
    private String authToken;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AuthConfig(boolean googleOAuthConfigured, boolean devLoginEnabled) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserProfile(Long id, String email, String displayName, String avatarUrl, String role) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AuthSession(String token, UserProfile user) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelemetrySummary(long totalEvents, long totalVideosTrimmed, double totalSecondsSaved, long totalBytesSaved) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RecipeComment(Long id, Long recipeId, Long userId, String authorName, String body, String createdAt) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RecipeVersion(Long id, Long recipeId, int versionNumber, String series, String description,
                                int episodeCount, String changeNote, Long editedByUserId, String createdAt) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RecipeSummary(Long id, String series, String description, int version,
                                int episodeCount, long downloadCount, double averageRating, int ratingCount) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PublicProfile(Long id, String displayName, String avatarUrl, String bio, String rank,
                                String customTitle, long score, long recipeCount, long totalDownloads,
                                long totalVideosTrimmed, double totalSecondsSaved,
                                List<RecipeSummary> recipes) {
        public PublicProfile {
            recipes = recipes != null ? List.copyOf(recipes) : List.of();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LeaderboardEntry(int position, Long userId, String displayName, String avatarUrl,
                                   String rank, long score, long primaryMetric, double secondaryMetric) {}

    public TrimDbApiClient() {
        this(AppSettings.getInstance().getTrimDbBaseUrl(), AppSettings.getInstance().getAuthToken());
    }

    public TrimDbApiClient(String baseUrl) {
        this(baseUrl, AppSettings.getInstance().getAuthToken());
    }

    public TrimDbApiClient(String baseUrl, String authToken) {
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.authToken = authToken != null ? authToken : "";
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        this.mapper = new ObjectMapper();
        this.mapper.registerModule(new JavaTimeModule());
        this.mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.mapper.enable(SerializationFeature.INDENT_OUTPUT);
    }

    public List<TrimRecipe> searchRecipes(String seriesQuery) throws IOException, InterruptedException {
        String url = baseUrl + "/api/recipes";
        if (seriesQuery != null && !seriesQuery.isBlank()) {
            url += "?series=" + URLEncoder.encode(seriesQuery, StandardCharsets.UTF_8);
        }

        HttpRequest request = requestBuilder(url)
                .header("Accept", "application/json")
                .GET()
                .build();

        logger.info("TrimDB API GET: {}", url);
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            List<TrimRecipe> recipes = mapper.readValue(response.body(), new TypeReference<>() {});
            logger.info("TrimDB search returned {} recipes", recipes.size());
            return recipes;
        }
        logger.error("TrimDB search failed with status {}: {}", response.statusCode(), response.body());
        return Collections.emptyList();
    }

    public TrimRecipe getRecipeById(long id) throws IOException, InterruptedException {
        String url = baseUrl + "/api/recipes/" + id;
        HttpRequest request = requestBuilder(url)
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), TrimRecipe.class);
        }
        logger.error("TrimDB getRecipeById failed with status {}: {}", response.statusCode(), response.body());
        return null;
    }

    public TrimRecipe uploadRecipe(TrimRecipe recipe) throws IOException, InterruptedException {
        String url = baseUrl + "/api/recipes";
        String json = mapper.writeValueAsString(recipe);

        HttpRequest request = requestBuilder(url)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        logger.info("TrimDB API POST: {} ({} episodes)", url, recipe.getEpisodeCount());
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200 || response.statusCode() == 201) {
            TrimRecipe saved = mapper.readValue(response.body(), TrimRecipe.class);
            logger.info("TrimDB upload successful for series: {}", saved.getSeries());
            return saved;
        }
        if (response.statusCode() == 401) {
            throw new IOException("Sign in to TrimDB first (TrimDB -> Account / Sign In...)");
        }
        logger.error("TrimDB upload failed with status {}: {}", response.statusCode(), response.body());
        return null;
    }

    public TrimRecipe updateRecipe(long recipeId, TrimRecipe recipe, String changeNote) throws IOException, InterruptedException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("series", recipe.getSeries() != null ? recipe.getSeries().trim() : "");
        payload.put("description", recipe.getDescription() != null ? recipe.getDescription().trim() : "");
        payload.put("changeNote", changeNote != null ? changeNote.trim() : "");
        payload.put("episodes", recipe.getEpisodes());

        String json = mapper.writeValueAsString(payload);
        HttpRequest request = requestBuilder(baseUrl + "/api/recipes/" + recipeId)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json))
                .build();

        logger.info("TrimDB API PUT: {} ({} episodes)", baseUrl + "/api/recipes/" + recipeId, recipe.getEpisodeCount());
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), TrimRecipe.class);
        }
        if (response.statusCode() == 401) {
            throw new IOException("Sign in to TrimDB first (TrimDB -> My Profile & Account...)");
        }
        if (response.statusCode() == 403) {
            throw new IOException("You can only update your own recipes.");
        }
        if (response.statusCode() == 404) {
            throw new IOException("Recipe not found.");
        }
        throw new IOException(extractServerError(response.statusCode(), response.body(), "Recipe update failed"));
    }

    public void incrementDownload(long id) {
        try {
            HttpRequest request = requestBuilder(baseUrl + "/api/recipes/" + id + "/download")
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
            httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            logger.warn("TrimDB incrementDownload failed for id {}: {}", id, e.getMessage());
        }
    }

    public void rateRecipe(long id, int score) throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/recipes/" + id + "/rate?score=" + score)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 401) {
            throw new IOException("Sign in to TrimDB first (TrimDB -> My Profile & Account...)");
        }
        if (response.statusCode() != 200) {
            throw new IOException(extractServerError(response.statusCode(), response.body(), "Rating failed"));
        }
    }

    public void reportRecipe(long id) throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/recipes/" + id + "/report")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 401) {
            throw new IOException("Sign in to TrimDB first (TrimDB -> My Profile & Account...)");
        }
        if (response.statusCode() == 409) {
            throw new IOException("You have already reported this recipe.");
        }
        if (response.statusCode() != 200) {
            throw new IOException(extractServerError(response.statusCode(), response.body(), "Report failed"));
        }
    }

    public List<TrimRecipe> getPopularRecipes() throws IOException, InterruptedException {
        String url = baseUrl + "/api/recipes/popular";
        HttpRequest request = requestBuilder(url)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), new TypeReference<>() {});
        }
        logger.error("TrimDB getPopularRecipes failed: {}", response.body());
        return Collections.emptyList();
    }

    public AuthConfig getAuthConfig() throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/auth/config")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), AuthConfig.class);
        }
        throw new IOException("Auth config unavailable (HTTP " + response.statusCode() + ")");
    }

    public AuthSession devLogin(String email, String displayName) throws IOException, InterruptedException {
        String body = mapper.writeValueAsString(Map.of("email", email, "displayName", displayName));
        HttpRequest request = requestBuilder(baseUrl + "/api/auth/dev-login")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            AuthSession session = mapper.readValue(response.body(), AuthSession.class);
            if (session != null && session.token() != null) {
                this.authToken = session.token();
            }
            return session;
        }
        throw new IOException("Dev login failed (HTTP " + response.statusCode() + "): " + response.body());
    }

    public AuthSession exchangeOAuthCode(String code, String codeVerifier) throws IOException, InterruptedException {
        String body = mapper.writeValueAsString(Map.of(
                "code", code != null ? code : "",
                "codeVerifier", codeVerifier != null ? codeVerifier : ""
        ));
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/auth/exchange"))
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            AuthSession session = mapper.readValue(response.body(), AuthSession.class);
            if (session != null && session.token() != null) {
                this.authToken = session.token();
            }
            return session;
        }
        throw new IOException(extractServerError(response.statusCode(), response.body(), "OAuth code exchange failed"));
    }

    public UserProfile getCurrentUser() throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/auth/me")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), UserProfile.class);
        }
        return null;
    }

    public TelemetrySummary getGlobalTelemetrySummary() throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/telemetry/summary")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), TelemetrySummary.class);
        }
        throw new IOException("Telemetry summary unavailable (HTTP " + response.statusCode() + ")");
    }

    public TelemetrySummary getMyTelemetrySummary() throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/telemetry/me")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), TelemetrySummary.class);
        }
        return null;
    }

    public void sendTelemetryEventAsync(int videosTrimmed, double secondsSaved, long bytesSaved, String trimMethod, String appVersion) {
        if (videosTrimmed <= 0) {
            return;
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("videosTrimmed", videosTrimmed);
            payload.put("secondsSaved", Math.max(0.0, secondsSaved));
            payload.put("bytesSaved", Math.max(0L, bytesSaved));
            payload.put("trimMethod", trimMethod != null ? trimMethod : "UNKNOWN");
            payload.put("appVersion", appVersion != null ? appVersion : AppVersion.CURRENT);

            String json = mapper.writeValueAsString(payload);
            HttpRequest request = requestBuilder(baseUrl + "/api/telemetry/events")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenAccept(response -> {
                        if (response.statusCode() >= 200 && response.statusCode() < 300) {
                            logger.info("Telemetry recorded ({} video(s), method={})", videosTrimmed, trimMethod);
                        } else {
                            logger.warn("Telemetry rejected (HTTP {}): {}", response.statusCode(), response.body());
                        }
                    })
                    .exceptionally(ex -> {
                        logger.warn("Telemetry upload failed (server offline or unreachable): {}", ex.getMessage());
                        return null;
                    });
        } catch (Exception e) {
            logger.debug("Telemetry serialization skipped: {}", e.getMessage());
        }
    }

    public boolean checkHealth() {
        try {
            HttpRequest request = requestBuilder(baseUrl + "/api/health")
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    public List<RecipeComment> getComments(long recipeId) throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/recipes/" + recipeId + "/comments")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), new TypeReference<>() {});
        }
        return Collections.emptyList();
    }

    public RecipeComment addComment(long recipeId, String bodyText) throws IOException, InterruptedException {
        String json = mapper.writeValueAsString(Map.of("body", bodyText));
        HttpRequest request = requestBuilder(baseUrl + "/api/recipes/" + recipeId + "/comments")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 201 || response.statusCode() == 200) {
            return mapper.readValue(response.body(), RecipeComment.class);
        }
        if (response.statusCode() == 401) {
            throw new IOException("Sign in first (TrimDB -> Account / Sign In...)");
        }
        throw new IOException("Comment failed (HTTP " + response.statusCode() + ")");
    }

    public List<RecipeVersion> getVersions(long recipeId) throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/recipes/" + recipeId + "/versions")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), new TypeReference<>() {});
        }
        return Collections.emptyList();
    }

    public TrimRecipe mergeRecipes(List<Long> sourceIds, String series, String description) throws IOException, InterruptedException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sourceRecipeIds", sourceIds);
        payload.put("series", series);
        payload.put("description", description != null ? description : "");
        HttpRequest request = requestBuilder(baseUrl + "/api/recipes/merge")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 201 || response.statusCode() == 200) {
            return mapper.readValue(response.body(), TrimRecipe.class);
        }
        throw new IOException("Merge failed (HTTP " + response.statusCode() + "): " + response.body());
    }

    public PublicProfile getPublicProfile(long userId) throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/users/" + userId)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), PublicProfile.class);
        }
        return null;
    }

    public UserProfile updateMyProfile(
            String displayName,
            String bio,
            String avatarUrl,
            String customTitle) throws IOException, InterruptedException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("displayName", displayName != null ? displayName.trim() : "");
        payload.put("bio", bio != null ? bio.trim() : "");
        payload.put("avatarUrl", avatarUrl != null ? avatarUrl.trim() : "");
        payload.put("customTitle", customTitle != null ? customTitle.trim() : "");

        HttpRequest request = requestBuilder(baseUrl + "/api/users/me")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), UserProfile.class);
        }
        if (response.statusCode() == 401) {
            throw new IOException("Sign in first (TrimDB -> My Profile & Account...)");
        }
        throw new IOException(extractServerError(response.statusCode(), response.body(), "Profile update failed"));
    }

    public UserProfile uploadMyAvatar(byte[] pngBytes) throws IOException, InterruptedException {
        if (pngBytes == null || pngBytes.length == 0) {
            throw new IllegalArgumentException("Avatar image bytes cannot be empty");
        }
        HttpRequest request = requestBuilder(baseUrl + "/api/users/me/avatar")
                .header("Content-Type", "image/png")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(pngBytes))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), UserProfile.class);
        }
        if (response.statusCode() == 401) {
            throw new IOException("Sign in first (TrimDB -> My Profile & Account...)");
        }
        throw new IOException(extractServerError(response.statusCode(), response.body(), "Avatar upload failed"));
    }

    public UserProfile deleteMyAvatar() throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/users/me/avatar")
                .header("Accept", "application/json")
                .DELETE()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), UserProfile.class);
        }
        if (response.statusCode() == 401) {
            throw new IOException("Sign in first (TrimDB -> My Profile & Account...)");
        }
        throw new IOException(extractServerError(response.statusCode(), response.body(), "Avatar removal failed"));
    }

    /**
     * Safely downloads avatar image bytes with SSRF protection (relative TrimDB avatar endpoints or
     * trusted Google avatar CDN only), redirect disabled, 5s timeout, and 512 KB cap.
     */
    public byte[] fetchSafeAvatarBytes(String rawAvatarUrl) throws IOException, InterruptedException {
        if (rawAvatarUrl == null || rawAvatarUrl.isBlank()) {
            return null;
        }
        String trimmed = rawAvatarUrl.trim();
        URI targetUri;
        if (trimmed.matches("^/api/users/\\d+/avatar(\\?.*)?$")) {
            targetUri = URI.create(baseUrl + trimmed);
        } else if (trimmed.toLowerCase(Locale.ROOT).startsWith("https://lh3.googleusercontent.com/")) {
            targetUri = URI.create(trimmed);
            if (targetUri.getRawUserInfo() != null || (targetUri.getPort() != -1 && targetUri.getPort() != 443)) {
                return null;
            }
        } else {
            logger.debug("Blocked untrusted external avatar URL fetch");
            return null;
        }

        HttpClient noRedirectClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(targetUri)
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "image/png, image/jpeg, image/*")
                .GET()
                .build();
        HttpResponse<InputStream> response = noRedirectClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            return null;
        }
        String contentType = response.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT);
        if (!contentType.startsWith("image/")) {
            return null;
        }
        final int maxBytes = 512 * 1024;
        try (InputStream is = response.body()) {
            byte[] data = is.readNBytes(maxBytes + 1);
            if (data.length == 0 || data.length > maxBytes) {
                return null;
            }
            return data;
        }
    }

    public boolean deleteRecipe(long recipeId) throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/recipes/" + recipeId)
                .header("Accept", "application/json")
                .DELETE()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200 || response.statusCode() == 204) {
            return true;
        }
        if (response.statusCode() == 401) {
            throw new IOException("Sign in required.");
        }
        if (response.statusCode() == 403) {
            throw new IOException("You can only delete your own recipes.");
        }
        if (response.statusCode() == 404) {
            throw new IOException("Recipe not found.");
        }
        throw new IOException(extractServerError(response.statusCode(), response.body(), "Delete recipe failed"));
    }

    private String extractServerError(int statusCode, String body, String fallbackPrefix) {
        if (body != null && !body.isBlank()) {
            try {
                var tree = mapper.readTree(body);
                if (tree.hasNonNull("message") && !tree.get("message").asText().isBlank()) {
                    return tree.get("message").asText();
                }
                if (tree.hasNonNull("error") && !tree.get("error").asText().isBlank()) {
                    return tree.get("error").asText();
                }
            } catch (Exception ignored) {
            }
        }
        return fallbackPrefix + " (HTTP " + statusCode + ")";
    }

    public List<LeaderboardEntry> getTopCreators(int limit) throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/leaderboard/creators?limit=" + limit)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), new TypeReference<>() {});
        }
        return Collections.emptyList();
    }

    public List<LeaderboardEntry> getTopTrimmers(int limit) throws IOException, InterruptedException {
        HttpRequest request = requestBuilder(baseUrl + "/api/leaderboard/trimmers?limit=" + limit)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200) {
            return mapper.readValue(response.body(), new TypeReference<>() {});
        }
        return Collections.emptyList();
    }

    /**
     * Sends a non-blocking /api/health warm-up ping so cold-sleeping cloud instances
     * (e.g., Render Free) begin booting as soon as the desktop app launches without
     * waking PostgreSQL or blocking UI startup.
     */
    public CompletableFuture<Boolean> warmUpAsync() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/api/health"))
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            return httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                    .thenApply(resp -> resp.statusCode() == 200)
                    .exceptionally(ex -> {
                        logger.debug("TrimDB warm-up ping skipped/failed for {}: {}", baseUrl, ex.getMessage());
                        return false;
                    });
        } catch (Exception e) {
            logger.debug("TrimDB warm-up ping could not start for {}: {}", baseUrl, e.getMessage());
            return CompletableFuture.completedFuture(false);
        }
    }

    private HttpRequest.Builder requestBuilder(String url) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(REQUEST_TIMEOUT);
        if (authToken != null && !authToken.isBlank()) {
            builder.header("Authorization", "Bearer " + authToken.trim());
        }
        return builder;
    }

    private static String normalizeBaseUrl(String url) {
        if (url == null || url.isBlank()) {
            return "http://localhost:8081";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = normalizeBaseUrl(baseUrl); }

    public String getAuthToken() { return authToken; }
    public void setAuthToken(String authToken) { this.authToken = authToken != null ? authToken : ""; }
}
