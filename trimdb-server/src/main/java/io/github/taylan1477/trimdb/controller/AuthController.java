package io.github.taylan1477.trimdb.controller;

import io.github.taylan1477.trimdb.dto.AuthResponse;
import io.github.taylan1477.trimdb.dto.DevLoginRequest;
import io.github.taylan1477.trimdb.dto.UserProfileDto;
import io.github.taylan1477.trimdb.entity.UserEntity;
import io.github.taylan1477.trimdb.repository.UserRepository;
import io.github.taylan1477.trimdb.security.AuthenticatedUser;
import io.github.taylan1477.trimdb.security.JwtTokenService;
import io.github.taylan1477.trimdb.security.LoopbackRedirectValidator;
import io.github.taylan1477.trimdb.security.OAuth2LoginSuccessHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository userRepository;
    private final JwtTokenService jwtTokenService;
    private final boolean devLoginEnabled;
    private final String googleClientId;

    public AuthController(
            UserRepository userRepository,
            JwtTokenService jwtTokenService,
            @Value("${trimdb.auth.dev-login-enabled:true}") boolean devLoginEnabled,
            @Value("${spring.security.oauth2.client.registration.google.client-id:not-configured}") String googleClientId) {
        this.userRepository = userRepository;
        this.jwtTokenService = jwtTokenService;
        this.devLoginEnabled = devLoginEnabled;
        this.googleClientId = googleClientId;
    }

    @GetMapping("/config")
    public Map<String, Object> getAuthConfig() {
        return Map.of(
                "googleOAuthConfigured", isGoogleOAuthConfigured(),
                "devLoginEnabled", devLoginEnabled
        );
    }

    @GetMapping("/google/start")
    public void startGoogleOAuth(
            @RequestParam("redirect_uri") String redirectUri,
            HttpServletRequest request,
            HttpServletResponse response) throws IOException {
        if (!LoopbackRedirectValidator.isValidLoopbackCallback(redirectUri)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"INVALID_REDIRECT_URI\",\"message\":\"Only localhost/127.0.0.1 /callback loopback URIs are allowed\"}");
            return;
        }
        if (!isGoogleOAuthConfigured()) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"OAUTH_NOT_CONFIGURED\",\"message\":\"Google OAuth2 client credentials are not configured on this server\"}");
            return;
        }
        request.getSession(true).setAttribute(OAuth2LoginSuccessHandler.SESSION_DESKTOP_REDIRECT_URI, redirectUri.trim());
        response.sendRedirect("/oauth2/authorization/google");
    }

    @PostMapping("/dev-login")
    public ResponseEntity<?> devLogin(@Valid @RequestBody DevLoginRequest request) {
        if (!devLoginEnabled) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "DEV_LOGIN_DISABLED", "message", "Developer quick login is disabled"));
        }

        String normalizedEmail = request.getEmail().trim().toLowerCase(Locale.ROOT);
        String googleSub = "dev:" + normalizedEmail;

        UserEntity user = userRepository.findByGoogleSub(googleSub)
                .or(() -> userRepository.findByEmail(normalizedEmail))
                .orElseGet(UserEntity::new);

        user.setGoogleSub(googleSub);
        user.setEmail(normalizedEmail);
        user.setDisplayName(request.getDisplayName().trim());
        user.setRole(user.getRole() != null ? user.getRole() : "USER");
        user.setLastLoginAt(LocalDateTime.now());
        user = userRepository.save(user);

        String token = jwtTokenService.createToken(user);
        UserProfileDto profile = new UserProfileDto(
                user.getId(), user.getEmail(), user.getDisplayName(), user.getAvatarUrl(), user.getRole()
        );
        return ResponseEntity.ok(new AuthResponse(token, profile));
    }

    @GetMapping("/me")
    public ResponseEntity<UserProfileDto> me(@AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return userRepository.findById(authUser.id())
                .map(u -> ResponseEntity.ok(new UserProfileDto(
                        u.getId(), u.getEmail(), u.getDisplayName(), u.getAvatarUrl(), u.getRole())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    private boolean isGoogleOAuthConfigured() {
        return googleClientId != null
                && !googleClientId.isBlank()
                && !"not-configured".equals(googleClientId)
                && !"your-google-client-id.apps.googleusercontent.com".equals(googleClientId);
    }
}
