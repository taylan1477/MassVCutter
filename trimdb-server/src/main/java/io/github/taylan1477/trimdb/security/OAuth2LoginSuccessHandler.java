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

    private final UserRepository userRepository;
    private final JwtTokenService jwtTokenService;
    private final ObjectMapper objectMapper;

    public OAuth2LoginSuccessHandler(
            UserRepository userRepository,
            JwtTokenService jwtTokenService,
            ObjectMapper objectMapper) {
        this.userRepository = userRepository;
        this.jwtTokenService = jwtTokenService;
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
        String name = oauthUser.getAttribute("name");
        String picture = oauthUser.getAttribute("picture");

        if (sub == null || email == null) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Missing required Google profile attributes");
            return;
        }

        UserEntity user = userRepository.findByGoogleSub(sub)
                .or(() -> userRepository.findByEmail(email))
                .orElseGet(UserEntity::new);

        user.setGoogleSub(sub);
        user.setEmail(email);
        user.setDisplayName(name != null && !name.isBlank() ? name : email);
        user.setAvatarUrl(picture);
        if (user.getRole() == null || user.getRole().isBlank()) {
            user.setRole("USER");
        }
        user.setLastLoginAt(LocalDateTime.now());
        user = userRepository.save(user);

        String jwt = jwtTokenService.createToken(user);

        HttpSession session = request.getSession(false);
        String redirectUri = session != null
                ? (String) session.getAttribute(SESSION_DESKTOP_REDIRECT_URI)
                : null;
        if (session != null) {
            session.removeAttribute(SESSION_DESKTOP_REDIRECT_URI);
        }

        if (LoopbackRedirectValidator.isValidLoopbackCallback(redirectUri)) {
            String target = redirectUri
                    + "?token=" + encode(jwt)
                    + "&name=" + encode(user.getDisplayName())
                    + "&email=" + encode(user.getEmail());
            response.sendRedirect(target);
            return;
        }

        AuthResponse payload = new AuthResponse(
                jwt,
                new UserProfileDto(user.getId(), user.getEmail(), user.getDisplayName(), user.getAvatarUrl(), user.getRole())
        );
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json");
        response.getWriter().write(objectMapper.writeValueAsString(payload));
    }

    private String encode(String value) {
        return URLEncoder.encode(value != null ? value : "", StandardCharsets.UTF_8);
    }
}
