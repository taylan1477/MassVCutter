package io.github.taylan1477.massvideocutter.core.trimdb;

import com.sun.net.httpserver.HttpServer;

import java.awt.Desktop;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * RFC 8252 loopback OAuth2 + PKCE (S256) helper for desktop sign-in via system browser.
 */
public class DesktopOAuthHelper {

    public record CallbackResult(String token, String displayName, String email) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

    public CallbackResult authenticateWithBrowser(String serverBaseUrl, long timeoutSeconds) throws Exception {
        return authenticate(serverBaseUrl, timeoutSeconds, uri -> {
            try {
                if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    throw new IllegalStateException("System browser launch is not supported on this platform");
                }
                Desktop.getDesktop().browse(uri);
            } catch (Exception e) {
                throw new RuntimeException("Failed to open browser: " + e.getMessage(), e);
            }
        });
    }

    /**
     * Starts an ephemeral IPv4 loopback HTTP callback server on 127.0.0.1, opens the OAuth start URL
     * with PKCE S256 challenge + anti-CSRF state nonce, and exchanges the returned short-lived code
     * via backchannel POST for the JWT session.
     */
    public CallbackResult authenticate(
            String serverBaseUrl,
            long timeoutSeconds,
            Consumer<URI> browserLauncher) throws Exception {

        String normalizedBase = validateAndNormalizeServerUrl(serverBaseUrl);
        String expectedState = randomUrlSafeToken(32);
        String codeVerifier = randomUrlSafeToken(48);
        String codeChallenge = computeS256Challenge(codeVerifier);

        InetAddress ipv4Loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        HttpServer server = HttpServer.create(new InetSocketAddress(ipv4Loopback, 0), 0);
        CompletableFuture<CallbackResult> future = new CompletableFuture<>();

        server.createContext("/callback", exchange -> {
            try {
                if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                    sendHtmlResponse(exchange, 405, "#ff5555", "Method Not Allowed", "Invalid callback request method.");
                    return;
                }

                Map<String, String> params;
                try {
                    params = parseQueryParams(exchange.getRequestURI().getRawQuery());
                } catch (IllegalArgumentException badQuery) {
                    sendHtmlResponse(exchange, 400, "#ff5555", "Sign-in Failed", "Malformed callback query parameters.");
                    return;
                }

                String returnedState = params.get("state");
                if (returnedState == null || !MessageDigest.isEqual(
                        expectedState.getBytes(StandardCharsets.UTF_8),
                        returnedState.getBytes(StandardCharsets.UTF_8))) {
                    sendHtmlResponse(exchange, 403, "#ff5555", "Sign-in Rejected",
                            "OAuth state mismatch. Please retry sign-in from MassVideoCutter.");
                    return;
                }

                String code = params.get("code");
                String directToken = params.get("token");

                if (code != null && !code.isBlank()) {
                    try {
                        TrimDbApiClient apiClient = new TrimDbApiClient(normalizedBase, "");
                        TrimDbApiClient.AuthSession session = apiClient.exchangeOAuthCode(code.trim(), codeVerifier);
                        String dispName = session.user() != null && session.user().displayName() != null
                                ? session.user().displayName() : "";
                        String userEmail = session.user() != null && session.user().email() != null
                                ? session.user().email() : "";
                        sendHtmlResponse(exchange, 200, "#FFA500", "Sign-in Complete",
                                "You may close this tab and return to MassVideoCutter.");
                        future.complete(new CallbackResult(session.token(), dispName, userEmail));
                    } catch (Exception ex) {
                        sendHtmlResponse(exchange, 400, "#ff5555", "Sign-in Failed",
                                "Could not exchange OAuth authorization code.");
                        future.completeExceptionally(ex);
                    }
                    return;
                }

                if (directToken != null && !directToken.isBlank()) {
                    String name = params.getOrDefault("name", "");
                    String email = params.getOrDefault("email", "");
                    sendHtmlResponse(exchange, 200, "#FFA500", "Sign-in Complete",
                            "You may close this tab and return to MassVideoCutter.");
                    future.complete(new CallbackResult(directToken, name, email));
                    return;
                }

                sendHtmlResponse(exchange, 400, "#ff5555", "Sign-in Failed",
                        "No authentication code was received.");
                future.completeExceptionally(new IOException("OAuth callback missing code"));
            } catch (Exception ex) {
                future.completeExceptionally(ex);
            } finally {
                exchange.close();
            }
        });

        server.start();
        try {
            int port = server.getAddress().getPort();
            String callbackUri = "http://127.0.0.1:" + port + "/callback";
            URI startUri = URI.create(normalizedBase
                    + "/api/auth/google/start?redirect_uri=" + URLEncoder.encode(callbackUri, StandardCharsets.UTF_8)
                    + "&state=" + URLEncoder.encode(expectedState, StandardCharsets.UTF_8)
                    + "&code_challenge=" + URLEncoder.encode(codeChallenge, StandardCharsets.UTF_8)
                    + "&code_challenge_method=S256");
            browserLauncher.accept(startUri);
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } finally {
            server.stop(1);
        }
    }

    static String validateAndNormalizeServerUrl(String serverBaseUrl) {
        if (serverBaseUrl == null || serverBaseUrl.isBlank()) {
            throw new IllegalArgumentException("Server base URL is required");
        }
        String trimmed = serverBaseUrl.trim();
        URI uri = URI.create(trimmed);
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("Server URL must not contain userinfo");
        }
        boolean isLoopback = "127.0.0.1".equals(host) || "localhost".equals(host);
        if (!"https".equals(scheme) && !("http".equals(scheme) && isLoopback)) {
            throw new IllegalArgumentException("Server URL must use https:// (or http:// for localhost)");
        }
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static void sendHtmlResponse(
            com.sun.net.httpserver.HttpExchange exchange,
            int status,
            String colorHex,
            String title,
            String message) throws IOException {
        String html = "<!DOCTYPE html><html><head><meta charset='UTF-8'><title>MassVideoCutter Sign-in</title></head>"
                + "<body style='font-family:sans-serif;background:#1a1a1a;color:#eee;text-align:center;padding:40px;'>"
                + "<h2 style='color:" + colorHex + ";'>" + title + "</h2>"
                + "<p>" + message + "</p></body></html>";
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Pragma", "no-cache");
        exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Connection", "close");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
            os.flush();
        }
    }

    private static String randomUrlSafeToken(int byteCount) {
        byte[] bytes = new byte[byteCount];
        RANDOM.nextBytes(bytes);
        return URL_ENCODER.encodeToString(bytes);
    }

    public static String computeS256Challenge(String verifier) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return URL_ENCODER.encodeToString(md.digest(verifier.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static Map<String, String> parseQueryParams(String rawQuery) {
        Map<String, String> params = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String val = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                params.put(key, val);
            }
        }
        return params;
    }
}
