package io.github.taylan1477.trimdb.security;

import io.github.taylan1477.trimdb.dto.AuthResponse;
import io.github.taylan1477.trimdb.dto.UserProfileDto;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory, single-use, short-lived authorization code store for desktop RFC 8252 PKCE OAuth2 exchange.
 */
@Component
public class DesktopOAuthCodeStore {

    private static final long CODE_TTL_SECONDS = 60L;
    private static final int MAX_ENTRIES = 2000;
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final SecureRandom RANDOM = new SecureRandom();

    private record Entry(
            String jwt,
            UserProfileDto user,
            String codeChallenge,
            Instant expiresAt
    ) {}

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    public String issueCode(String jwt, UserProfileDto user, String codeChallenge) {
        if (jwt == null || jwt.isBlank() || user == null || codeChallenge == null || codeChallenge.isBlank()) {
            throw new IllegalArgumentException("Missing PKCE exchange state");
        }
        Instant now = Instant.now();
        if (entries.size() >= MAX_ENTRIES) {
            entries.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
            if (entries.size() >= MAX_ENTRIES) {
                entries.clear();
            }
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String code = URL_ENCODER.encodeToString(raw);
        entries.put(code, new Entry(jwt, user, codeChallenge, now.plusSeconds(CODE_TTL_SECONDS)));
        return code;
    }

    public Optional<AuthResponse> exchange(String code, String codeVerifier) {
        if (code == null || code.isBlank() || codeVerifier == null || codeVerifier.length() < 43) {
            return Optional.empty();
        }
        Entry entry = entries.remove(code.trim());
        if (entry == null || entry.expiresAt().isBefore(Instant.now())) {
            return Optional.empty();
        }
        String computedChallenge = sha256Base64Url(codeVerifier.trim());
        if (!MessageDigest.isEqual(
                computedChallenge.getBytes(StandardCharsets.UTF_8),
                entry.codeChallenge().getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        return Optional.of(new AuthResponse(entry.jwt(), entry.user()));
    }

    public static String sha256Base64Url(String verifier) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(verifier.getBytes(StandardCharsets.UTF_8));
            return URL_ENCODER.encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
