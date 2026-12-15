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
    void desktopOAuthHelperCapturesPkceCodeWithStateValidation() throws Exception {
        AtomicReference<String> exchangeBody = new AtomicReference<>();
        HttpServer mockApi = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        mockApi.createContext("/api/auth/exchange", exchange -> {
            exchangeBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = "{\"token\":\"google-jwt\",\"user\":{\"id\":1,\"email\":\"t@gmail.com\",\"displayName\":\"Taylan\",\"role\":\"USER\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });
        mockApi.start();

        try {
            String serverBase = "http://127.0.0.1:" + mockApi.getAddress().getPort();
            DesktopOAuthHelper helper = new DesktopOAuthHelper();
            DesktopOAuthHelper.CallbackResult result = helper.authenticate(
                    serverBase,
                    5,
                    startUri -> {
                        String rawQuery = startUri.getRawQuery();
                        var params = DesktopOAuthHelper.parseQueryParams(rawQuery);
                        String redirectUri = params.get("redirect_uri");
                        String state = params.get("state");
                        String codeChallenge = params.get("code_challenge");
                        assertNotNull(redirectUri);
                        assertNotNull(state);
                        assertNotNull(codeChallenge);
                        assertEquals("S256", params.get("code_challenge_method"));

                        try {
                            // Wrong state must be rejected with 403 without killing login wait
                            HttpResponse<String> badStateRes = HttpClient.newHttpClient().send(
                                    HttpRequest.newBuilder(URI.create(redirectUri + "?code=evil&state=wrong-state")).GET().build(),
                                    HttpResponse.BodyHandlers.ofString()
                            );
                            assertEquals(403, badStateRes.statusCode());

                            // Valid state + code exchanges via PKCE POST /api/auth/exchange
                            HttpResponse<String> response = HttpClient.newHttpClient().send(
                                    HttpRequest.newBuilder(URI.create(redirectUri + "?code=auth-code-123&state=" + state)).GET().build(),
                                    HttpResponse.BodyHandlers.ofString()
                            );
                            assertEquals(200, response.statusCode());
                            assertTrue(response.body().contains("Sign-in Complete"));
                            assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(""));
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }
            );

            assertEquals("google-jwt", result.token());
            assertEquals("Taylan", result.displayName());
            assertEquals("t@gmail.com", result.email());
            assertNotNull(exchangeBody.get());
            assertTrue(exchangeBody.get().contains("auth-code-123"));
            assertTrue(exchangeBody.get().contains("codeVerifier"));
        } finally {
            mockApi.stop(0);
        }
    }

    @Test
    void warmUpAsyncReturnsTrueOn200AndFalseOnFailure() throws Exception {
        HttpServer upServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        upServer.createContext("/api/health", exchange -> {
            byte[] resp = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(resp); }
        });
        upServer.start();
        try {
            String baseUrl = "http://127.0.0.1:" + upServer.getAddress().getPort();
            TrimDbApiClient client = new TrimDbApiClient(baseUrl, "");
            assertTrue(client.warmUpAsync().get(5, TimeUnit.SECONDS));
        } finally {
            upServer.stop(0);
        }

        HttpServer failingServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        failingServer.createContext("/api/health", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        failingServer.start();
        try {
            String failingUrl = "http://127.0.0.1:" + failingServer.getAddress().getPort();
            assertFalse(new TrimDbApiClient(failingUrl, "").warmUpAsync().get(5, TimeUnit.SECONDS));
        } finally {
            failingServer.stop(0);
        }

        // Unreachable port returns false quietly without throwing
        assertFalse(new TrimDbApiClient("http://127.0.0.1:1", "").warmUpAsync().get(5, TimeUnit.SECONDS));
    }
}
