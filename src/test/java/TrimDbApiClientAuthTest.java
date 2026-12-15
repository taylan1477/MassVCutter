import com.sun.net.httpserver.HttpServer;
import io.github.taylan1477.massvideocutter.core.trimdb.DesktopOAuthHelper;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class TrimDbApiClientAuthTest {

    @Test
    void clientForwardsBearerTokenAndHandlesAuthAndTelemetry(@TempDir Path tempDir) throws Exception {
        AtomicReference<String> receivedAuthOnUpload = new AtomicReference<>();
        AtomicReference<String> receivedTelemetryBody = new AtomicReference<>();
        CountDownLatch telemetryLatch = new CountDownLatch(1);

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/api/auth/config", exchange -> {
            byte[] resp = "{\"googleOAuthConfigured\":false,\"devLoginEnabled\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });
        server.createContext("/api/auth/dev-login", exchange -> {
            byte[] resp = "{\"token\":\"jwt-123\",\"user\":{\"id\":7,\"email\":\"u@t.dev\",\"displayName\":\"User7\",\"role\":\"USER\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });
        server.createContext("/api/recipes", exchange -> {
            receivedAuthOnUpload.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] resp = "{\"id\":99,\"series\":\"TestSeries\",\"episodeCount\":1}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });
        server.createContext("/api/telemetry/events", exchange -> {
            receivedTelemetryBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = "{\"id\":1,\"status\":\"recorded\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
            telemetryLatch.countDown();
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            TrimDbApiClient client = new TrimDbApiClient(baseUrl, "");

            TrimDbApiClient.AuthConfig cfg = client.getAuthConfig();
            assertFalse(cfg.googleOAuthConfigured());
            assertTrue(cfg.devLoginEnabled());

            TrimDbApiClient.AuthSession session = client.devLogin("u@t.dev", "User7");
            assertEquals("jwt-123", session.token());
            assertEquals("User7", session.user().displayName());

            TrimRecipe recipe = new TrimRecipe();
            recipe.setSeries("TestSeries");
            recipe.setEpisodes(List.of(new EpisodeTrim(1, 1400.0)));
            TrimRecipe uploaded = client.uploadRecipe(recipe);
            assertNotNull(uploaded);
            assertEquals(99L, uploaded.getId());
            assertEquals("Bearer jwt-123", receivedAuthOnUpload.get());

            client.sendTelemetryEventAsync(3, 180.0, 1024L, "MANUAL", "0.6.0");
            assertTrue(telemetryLatch.await(5, TimeUnit.SECONDS));
            assertTrue(receivedTelemetryBody.get().contains("\"videosTrimmed\" : 3")
                    || receivedTelemetryBody.get().contains("\"videosTrimmed\":3"));

            // Also verify AppSettings JSON round-trip in isolated temp file
            Path cfgFile = tempDir.resolve("config.json");
            AppSettings settings = AppSettings.getInstance();
            String prevToken = settings.getAuthToken();
            String prevUrl = settings.getTrimDbBaseUrl();
            String prevMalId = settings.getMalClientId();
            boolean prevSuppress = settings.isSuppressTrimDbPrompt();
            try {
                settings.setTrimDbBaseUrl(baseUrl);
                settings.setAuthToken("jwt-123");
                settings.setUserDisplayName("User7");
                settings.setUserEmail("u@t.dev");
                settings.setMalClientId("mal-test-id");
                settings.setSuppressTrimDbPrompt(true);
                settings.saveTo(cfgFile);

                settings.clearAuth();
                settings.setMalClientId("");
                settings.setSuppressTrimDbPrompt(false);
                assertFalse(settings.isLoggedIn());
                assertFalse(settings.isSuppressTrimDbPrompt());
                settings.loadFrom(cfgFile);
                assertTrue(settings.isLoggedIn());
                assertEquals("jwt-123", settings.getAuthToken());
                assertEquals("User7", settings.getUserDisplayName());
                assertEquals(baseUrl, settings.getTrimDbBaseUrl());
                assertEquals("mal-test-id", settings.getMalClientId());
                assertTrue(settings.isSuppressTrimDbPrompt());
            } finally {
                settings.setAuthToken(prevToken);
                settings.setTrimDbBaseUrl(prevUrl);
                settings.setMalClientId(prevMalId);
                settings.setSuppressTrimDbPrompt(prevSuppress);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void desktopOAuthHelperCapturesLoopbackCallback() throws Exception {
        DesktopOAuthHelper helper = new DesktopOAuthHelper();
        DesktopOAuthHelper.CallbackResult result = helper.authenticate(
                "http://127.0.0.1:8081",
                5,
                startUri -> {
                    String rawQuery = startUri.getRawQuery();
                    String redirectUri = DesktopOAuthHelper.parseQueryParams(rawQuery).get("redirect_uri");
                    assertNotNull(redirectUri);
                    URI callback = URI.create(redirectUri + "?token=google-jwt&name=Taylan&email=t@gmail.com");
                    try {
                        HttpResponse<String> response = HttpClient.newHttpClient().send(
                                HttpRequest.newBuilder(callback).GET().build(),
                                HttpResponse.BodyHandlers.ofString()
                        );
                        assertEquals(200, response.statusCode());
                        assertTrue(response.body().contains("Sign-in Complete"));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }
        );

        assertEquals("google-jwt", result.token());
        assertEquals("Taylan", result.displayName());
        assertEquals("t@gmail.com", result.email());
    }
}
