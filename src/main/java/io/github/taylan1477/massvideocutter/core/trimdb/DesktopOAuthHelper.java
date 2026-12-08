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
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * RFC 8252 loopback OAuth2 helper for desktop sign-in via system browser.
 */
public class DesktopOAuthHelper {

    public record CallbackResult(String token, String displayName, String email) {}

    public CallbackResult authenticateWithBrowser(String serverBaseUrl, long timeoutSeconds) throws Exception {
        return authenticate(serverBaseUrl, timeoutSeconds, uri -> {
            try {
                if (!Desktop.isDesktopSupported()) {
                    throw new IllegalStateException("System browser launch is not supported on this platform");
                }
                Desktop.getDesktop().browse(uri);
            } catch (Exception e) {
                throw new RuntimeException("Failed to open browser: " + e.getMessage(), e);
            }
        });
    }

    /**
     * Starts an ephemeral loopback HTTP callback server on 127.0.0.1, invokes browserLauncher
     * with the server's OAuth start URL, and waits for the /callback redirect.
     */
    public CallbackResult authenticate(
            String serverBaseUrl,
            long timeoutSeconds,
            Consumer<URI> browserLauncher) throws Exception {

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        CompletableFuture<CallbackResult> future = new CompletableFuture<>();

        server.createContext("/callback", exchange -> {
            try {
                Map<String, String> params = parseQueryParams(exchange.getRequestURI().getRawQuery());
                String token = params.get("token");
                String name = params.getOrDefault("name", "");
                String email = params.getOrDefault("email", "");

                String html;
                int status;
                boolean hasToken = token != null && !token.isBlank();
                if (hasToken) {
                    status = 200;
                    html = "<!DOCTYPE html><html><head><meta charset='UTF-8'><title>MassVideoCutter Sign-in</title></head>"
                            + "<body style='font-family:sans-serif;background:#1a1a1a;color:#eee;text-align:center;padding:40px;'>"
                            + "<h2 style='color:#FFA500;'>Sign-in Complete</h2>"
                            + "<p>You may close this tab and return to MassVideoCutter.</p></body></html>";
                } else {
                    status = 400;
                    html = "<!DOCTYPE html><html><head><meta charset='UTF-8'><title>MassVideoCutter Sign-in</title></head>"
                            + "<body style='font-family:sans-serif;background:#1a1a1a;color:#eee;text-align:center;padding:40px;'>"
                            + "<h2 style='color:#ff5555;'>Sign-in Failed</h2>"
                            + "<p>No authentication token was received.</p></body></html>";
                }

                byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/html; charset=UTF-8");
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(status, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                    os.flush();
                }

                if (hasToken) {
                    future.complete(new CallbackResult(token, name, email));
                } else {
                    future.completeExceptionally(new IOException("OAuth callback missing token"));
                }
            } catch (Exception ex) {
                future.completeExceptionally(ex);
            }
        });

        server.start();
        try {
            int port = server.getAddress().getPort();
            String callbackUri = "http://127.0.0.1:" + port + "/callback";
            String normalizedBase = serverBaseUrl.endsWith("/")
                    ? serverBaseUrl.substring(0, serverBaseUrl.length() - 1)
                    : serverBaseUrl;
            URI startUri = URI.create(normalizedBase + "/api/auth/google/start?redirect_uri="
                    + URLEncoder.encode(callbackUri, StandardCharsets.UTF_8));
            browserLauncher.accept(startUri);
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } finally {
            server.stop(1);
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
