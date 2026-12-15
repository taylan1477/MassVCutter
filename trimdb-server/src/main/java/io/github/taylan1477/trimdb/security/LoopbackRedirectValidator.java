package io.github.taylan1477.trimdb.security;

import java.net.URI;

/**
 * Validates desktop OAuth loopback redirect URIs (RFC 8252).
 * Only permits http://127.0.0.1:<port>/callback or http://localhost:<port>/callback.
 */
public final class LoopbackRedirectValidator {

    private LoopbackRedirectValidator() {}

    public static boolean isValidLoopbackCallback(String rawUri) {
        if (rawUri == null || rawUri.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(rawUri.trim());
            if (!"http".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            String host = uri.getHost();
            if (!"127.0.0.1".equals(host) && !"localhost".equalsIgnoreCase(host)) {
                return false;
            }
            if (uri.getUserInfo() != null) {
                return false;
            }
            int port = uri.getPort();
            if (port < 1024 || port > 65535) {
                return false;
            }
            return "/callback".equals(uri.getRawPath()) && uri.getRawQuery() == null && uri.getRawFragment() == null;
        } catch (Exception e) {
            return false;
        }
    }
}
