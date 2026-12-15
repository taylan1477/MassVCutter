package io.github.taylan1477.trimdb.security;

import io.github.taylan1477.trimdb.entity.UserEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class JwtTokenService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final int MIN_SECRET_BYTES = 32;
    private static final Set<String> KNOWN_WEAK_SECRETS = Set.of(
            "local-dev-only-secret-key-please-change-in-production-32bytes",
            "change-this-to-a-long-random-secret-key-at-least-32-bytes",
            "change_me_in_prod",
            "secret"
    );
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private final ObjectMapper objectMapper;
    private final byte[] secretBytes;
    private final long expirationSeconds;

    @Autowired
    public JwtTokenService(
            ObjectMapper objectMapper,
            Environment environment,
            @Value("${trimdb.auth.jwt-secret}") String secret,
            @Value("${trimdb.auth.jwt-expiration-seconds:604800}") long expirationSeconds) {
        this(objectMapper, secret, expirationSeconds, environment != null && environment.acceptsProfiles(Profiles.of("prod")));
    }

    public JwtTokenService(
            ObjectMapper objectMapper,
            String secret,
            long expirationSeconds) {
        this(objectMapper, secret, expirationSeconds, false);
    }

    public JwtTokenService(
            ObjectMapper objectMapper,
            String secret,
            long expirationSeconds,
            boolean strictProdCheck) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("TRIMDB_JWT_SECRET must not be blank");
        }
        String trimmed = secret.trim();
        byte[] bytes = trimmed.getBytes(StandardCharsets.UTF_8);
        if (strictProdCheck) {
            if (bytes.length < MIN_SECRET_BYTES) {
                throw new IllegalStateException("TRIMDB_JWT_SECRET must be at least 32 bytes in production");
            }
            if (KNOWN_WEAK_SECRETS.contains(trimmed)) {
                throw new IllegalStateException("Refusing to start in prod profile with default/placeholder JWT secret");
            }
        }
        this.objectMapper = objectMapper;
        this.secretBytes = bytes;
        this.expirationSeconds = expirationSeconds;
    }

    public String createToken(UserEntity user) {
        return createToken(new AuthenticatedUser(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getRole()
        ));
    }

    public String createToken(AuthenticatedUser user) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", String.valueOf(user.id()));
        payload.put("email", user.email());
        payload.put("name", user.displayName());
        payload.put("role", user.role());
        payload.put("iat", now);
        payload.put("exp", now + expirationSeconds);

        String encodedHeader = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(header));
        String encodedPayload = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));
        String signingInput = encodedHeader + "." + encodedPayload;
        String signature = sign(signingInput);
        return signingInput + "." + signature;
    }

    public Optional<AuthenticatedUser> verifyToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            byte[] headerBytes = URL_DECODER.decode(parts[0]);
            Map<String, Object> header = objectMapper.readValue(headerBytes, new TypeReference<>() {});
            if (!"HS256".equals(header.get("alg"))) {
                return Optional.empty();
            }

            String signingInput = parts[0] + "." + parts[1];
            String expectedSig = sign(signingInput);
            if (!MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    parts[2].getBytes(StandardCharsets.UTF_8))) {
                return Optional.empty();
            }

            byte[] payloadBytes = URL_DECODER.decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, new TypeReference<>() {});

            Object expObj = claims.get("exp");
            long exp = expObj instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(expObj));
            if (Instant.now().getEpochSecond() >= exp) {
                return Optional.empty();
            }

            Long id = Long.parseLong(String.valueOf(claims.get("sub")));
            String email = String.valueOf(claims.get("email"));
            String name = String.valueOf(claims.get("name"));
            String role = claims.get("role") != null ? String.valueOf(claims.get("role")) : "USER";
            return Optional.of(new AuthenticatedUser(id, email, name, role));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return URL_ENCODER.encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to sign JWT token", e);
        }
    }
}
