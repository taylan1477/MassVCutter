package io.github.taylan1477.trimdb.security;

import io.github.taylan1477.trimdb.dto.AuthResponse;
import io.github.taylan1477.trimdb.dto.UserProfileDto;
import io.github.taylan1477.trimdb.entity.UserEntity;
import io.github.taylan1477.trimdb.repository.UserRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

@Component
public class OAuth2LoginSuccessHandler implements AuthenticationSuccessHandler {

    public static final String SESSION_DESKTOP_REDIRECT_URI = "DESKTOP_REDIRECT_URI";
    public static final String SESSION_DESKTOP_STATE = "DESKTOP_STATE";
    public static final String SESSION_DESKTOP_CODE_CHALLENGE = "DESKTOP_CODE_CHALLENGE";

    private final UserRepository userRepository;
    private final JwtTokenService jwtTokenService;
    private final DesktopOAuthCodeStore codeStore;
    private final ObjectMapper objectMapper;

    public OAuth2LoginSuccessHandler(
            UserRepository userRepository,
            JwtTokenService jwtTokenService,
            DesktopOAuthCodeStore codeStore,
            ObjectMapper objectMapper) {
        this.userRepository = userRepository;
        this.jwtTokenService = jwtTokenService;
        this.codeStore = codeStore;
        this.objectMapper = objectMapper;
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {

        OAuth2User oauthUser = (OAuth2User) authentication.getPrincipal();
        String sub = oauthUser.getAttribute("sub");
        String email = oauthUser.getAttribute("email");
        Boolean emailVerified = oauthUser.getAttribute("email_verified");
        String name = oauthUser.getAttribute("name");
        String picture = oauthUser.getAttribute("picture");

        if (sub == null || email == null) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Missing required Google profile attributes");
            return;
        }

        UserEntity user = userRepository.findByGoogleSub(sub).orElse(null);
        if (user == null) {
            if (Boolean.TRUE.equals(emailVerified)) {
                user = userRepository.findByEmail(email).orElseGet(UserEntity::new);
            } else {
                user = new UserEntity();
            }
        }

        user.setGoogleSub(sub);
        user.setEmail(email);
        if (user.getDisplayName() == null || user.getDisplayName().isBlank()) {
            user.setDisplayName(name != null && !name.isBlank() ? name : email);
        }
        // Only apply Google picture when no local avatar is stored
        if (user.getAvatarData() == null
                && (user.getAvatarUrl() == null || user.getAvatarUrl().isBlank())
                && picture != null
                && picture.startsWith("https://lh3.googleusercontent.com/")) {
            user.setAvatarUrl(picture);
        }
        if (user.getRole() == null || user.getRole().isBlank()) {
            user.setRole("USER");
        }
        user.setLastLoginAt(LocalDateTime.now());
        user = userRepository.save(user);

        String jwt = jwtTokenService.createToken(user);
        UserProfileDto profile = new UserProfileDto(
                user.getId(), user.getEmail(), user.getDisplayName(), user.getAvatarUrl(), user.getRole()
        );

        HttpSession session = request.getSession(false);
        String redirectUri = null;
        String state = null;
        String codeChallenge = null;
        if (session != null) {
            redirectUri = (String) session.getAttribute(SESSION_DESKTOP_REDIRECT_URI);
            state = (String) session.getAttribute(SESSION_DESKTOP_STATE);
            codeChallenge = (String) session.getAttribute(SESSION_DESKTOP_CODE_CHALLENGE);
            session.invalidate();
        }
        SecurityContextHolder.clearContext();

        if (LoopbackRedirectValidator.isValidLoopbackCallback(redirectUri)) {
            StringBuilder target = new StringBuilder(redirectUri);
            if (codeChallenge != null && !codeChallenge.isBlank()) {
                String authCode = codeStore.issueCode(jwt, profile, codeChallenge);
                target.append("?code=").append(encode(authCode));
            } else {
                target.append("?token=").append(encode(jwt))
                        .append("&name=").append(encode(user.getDisplayName()))
                        .append("&email=").append(encode(user.getEmail()));
            }
            if (state != null && !state.isBlank()) {
                target.append("&state=").append(encode(state));
            }
            response.sendRedirect(target.toString());
            return;
        }

        AuthResponse payload = new AuthResponse(jwt, profile);
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json");
        response.getWriter().write(objectMapper.writeValueAsString(payload));
    }

    private String encode(String value) {
        return URLEncoder.encode(value != null ? value : "", StandardCharsets.UTF_8);
    }
}
