package io.github.taylan1477.trimdb;

import io.github.taylan1477.trimdb.security.AuthenticatedUser;
import io.github.taylan1477.trimdb.security.JwtTokenService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokenServiceTest {

    private static final String TEST_SECRET = "test-secret-key-with-at-least-32-bytes-1234";

    @Test
    void createsAndVerifiesValidToken() {
        JwtTokenService service = new JwtTokenService(new ObjectMapper(), TEST_SECRET, 3600);
        AuthenticatedUser user = new AuthenticatedUser(42L, "dev@example.com", "Taylan", "USER");

        String token = service.createToken(user);
        Optional<AuthenticatedUser> verified = service.verifyToken(token);

        assertTrue(verified.isPresent());
        assertEquals(42L, verified.get().id());
        assertEquals("dev@example.com", verified.get().email());
        assertEquals("Taylan", verified.get().displayName());
        assertEquals("USER", verified.get().role());
    }

    @Test
    void rejectsTamperedTokenSignature() {
        JwtTokenService service = new JwtTokenService(new ObjectMapper(), TEST_SECRET, 3600);
        String token = service.createToken(new AuthenticatedUser(1L, "a@b.com", "User", "USER"));
        String tampered = token.substring(0, token.length() - 2) + "XX";

        assertTrue(service.verifyToken(tampered).isEmpty());
    }

    @Test
    void rejectsExpiredToken() {
        JwtTokenService service = new JwtTokenService(new ObjectMapper(), TEST_SECRET, -10);
        String token = service.createToken(new AuthenticatedUser(1L, "a@b.com", "User", "USER"));

        assertTrue(service.verifyToken(token).isEmpty());
    }

    @Test
    void rejectsWeakOrDefaultSecretInStrictProdMode() {
        assertThrows(IllegalStateException.class, () ->
                new JwtTokenService(new ObjectMapper(), "local-dev-only-secret-key-please-change-in-production-32bytes", 3600, true));
        assertThrows(IllegalStateException.class, () ->
                new JwtTokenService(new ObjectMapper(), "short-secret", 3600, true));
        assertThrows(IllegalStateException.class, () ->
                new JwtTokenService(new ObjectMapper(), "   ", 3600, false));
    }
}
