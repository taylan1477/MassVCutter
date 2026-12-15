package io.github.taylan1477.trimdb.controller;

import io.github.taylan1477.trimdb.dto.AuthResponse;
import io.github.taylan1477.trimdb.dto.DevLoginRequest;
import io.github.taylan1477.trimdb.dto.UserProfileDto;
import io.github.taylan1477.trimdb.entity.UserEntity;
import io.github.taylan1477.trimdb.repository.UserRepository;
import io.github.taylan1477.trimdb.security.AuthenticatedUser;
import io.github.taylan1477.trimdb.security.DesktopOAuthCodeStore;
import io.github.taylan1477.trimdb.security.JwtTokenService;
import io.github.taylan1477.trimdb.security.LoopbackRedirectValidator;
import io.github.taylan1477.trimdb.security.OAuth2LoginSuccessHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Pattern SAFE_TOKEN_PARAM = Pattern.compile("^[A-Za-z0-9_-]{8,128}$");
    private static final Pattern SAFE_CHALLENGE_PARAM = Pattern.compile("^[A-Za-z0-9_-]{43,128}$");

    private final UserRepository userRepository;
    private final JwtTokenService jwtTokenService;
    private final DesktopOAuthCodeStore codeStore;
    private final boolean devLoginEnabled;
    private final String googleClientId;

    @Autowired
    public AuthController(
            UserRepository userRepository,
            JwtTokenService jwtTokenService,
            DesktopOAuthCodeStore codeStore,
            Environment environment,
            @Value("${trimdb.auth.dev-login-enabled:false}") boolean devLoginEnabled,
            @Value("${spring.security.oauth2.client.registration.google.client-id:not-configured}") String googleClientId) {
        if (devLoginEnabled && environment != null && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("dev-login cannot be enabled under the prod profile");
        }
        this.userRepository = userRepository;
        this.jwtTokenService = jwtTokenService;
        this.codeStore = codeStore;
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
            @RequestParam(value = "state", required = false) String state,
            @RequestParam(value = "code_challenge", required = false) String codeChallenge,
            @RequestParam(value = "code_challenge_method", required = false) String codeChallengeMethod,
            HttpServletRequest request,
            HttpServletResponse response) throws IOException {
        if (!LoopbackRedirectValidator.isValidLoopbackCallback(redirectUri)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"INVALID_REDIRECT_URI\",\"message\":\"Only localhost/127.0.0.1 /callback loopback URIs are allowed\"}");
            return;
        }
        if (state != null && !state.isBlank() && !SAFE_TOKEN_PARAM.matcher(state.trim()).matches()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"INVALID_STATE\",\"message\":\"Invalid OAuth state format\"}");
            return;
        }
        if (codeChallenge != null && !codeChallenge.isBlank()) {
            if (!SAFE_CHALLENGE_PARAM.matcher(codeChallenge.trim()).matches()
                    || !"S256".equalsIgnoreCase(codeChallengeMethod != null ? codeChallengeMethod.trim() : "")) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                response.setContentType("application/json");
                response.getWriter().write("{\"error\":\"INVALID_PKCE\",\"message\":\"PKCE S256 code_challenge required\"}");
                return;
            }
        }
        if (!isGoogleOAuthConfigured()) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"OAUTH_NOT_CONFIGURED\",\"message\":\"Google OAuth2 client credentials are not configured on this server\"}");
            return;
        }
        HttpSession session = request.getSession(true);
        session.setAttribute(OAuth2LoginSuccessHandler.SESSION_DESKTOP_REDIRECT_URI, redirectUri.trim());
        if (state != null && !state.isBlank()) {
            session.setAttribute(OAuth2LoginSuccessHandler.SESSION_DESKTOP_STATE, state.trim());
        } else {
            session.removeAttribute(OAuth2LoginSuccessHandler.SESSION_DESKTOP_STATE);
        }
        if (codeChallenge != null && !codeChallenge.isBlank()) {
            session.setAttribute(OAuth2LoginSuccessHandler.SESSION_DESKTOP_CODE_CHALLENGE, codeChallenge.trim());
        } else {
            session.removeAttribute(OAuth2LoginSuccessHandler.SESSION_DESKTOP_CODE_CHALLENGE);
        }
        response.sendRedirect("/oauth2/authorization/google");
    }

    @PostMapping("/exchange")
    public ResponseEntity<?> exchangeAuthCode(@RequestBody Map<String, String> body) {
        if (body == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "INVALID_CODE", "message", "Invalid or expired authorization code"));
        }
        String code = body.get("code");
        String codeVerifier = body.get("codeVerifier");
        Optional<AuthResponse> result = codeStore.exchange(code, codeVerifier);
        if (result.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "INVALID_CODE", "message", "Invalid, expired, or already-used authorization code"));
        }
        return ResponseEntity.ok(result.get());
    }

    @PostMapping("/dev-login")
    public ResponseEntity<?> devLogin(@Valid @RequestBody DevLoginRequest request) {
        if (!devLoginEnabled) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "DEV_LOGIN_DISABLED", "message", "Developer quick login is disabled"));
        }

        String normalizedEmail = request.getEmail().trim().toLowerCase(Locale.ROOT);
        String googleSub = "dev:" + normalizedEmail;

        UserEntity user = userRepository.findByGoogleSub(googleSub).orElse(null);
        if (user == null) {
            Optional<UserEntity> byEmail = userRepository.findByEmail(normalizedEmail);
            if (byEmail.isPresent()) {
                UserEntity existing = byEmail.get();
                if (existing.getGoogleSub() != null && !existing.getGoogleSub().startsWith("dev:")) {
                    return ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(Map.of("error", "ACCOUNT_EXISTS", "message", "Email is bound to a verified OAuth account"));
                }
                user = existing;
            } else {
                user = new UserEntity();
            }
        }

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
