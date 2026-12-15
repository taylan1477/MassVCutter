package io.github.taylan1477.trimdb.security;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final RateLimitingFilter rateLimitingFilter;
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final OAuth2LoginSuccessHandler oauth2SuccessHandler;
    private final List<String> corsAllowedOrigins;

    public SecurityConfig(
            RateLimitingFilter rateLimitingFilter,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            OAuth2LoginSuccessHandler oauth2SuccessHandler,
            @Value("${trimdb.cors.allowed-origins:}") String corsAllowedOrigins) {
        this.rateLimitingFilter = rateLimitingFilter;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.oauth2SuccessHandler = oauth2SuccessHandler;
        this.corsAllowedOrigins = parseOrigins(corsAllowedOrigins);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/**"))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .exceptionHandling(ex -> ex
                        .defaultAuthenticationEntryPointFor(
                                (request, response, authException) -> {
                                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                                    response.setContentType("application/json");
                                    response.getWriter().write("{\"error\":\"UNAUTHORIZED\",\"message\":\"Authentication required\"}");
                                },
                                request -> request.getRequestURI().startsWith("/api/")
                        )
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/api/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/config", "/api/auth/google/start").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/dev-login", "/api/auth/exchange").permitAll()
                        .requestMatchers("/oauth2/**", "/login/oauth2/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/recipes", "/api/recipes/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/users/*", "/api/users/*/avatar", "/api/leaderboard/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/recipes/*/download").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/telemetry/events").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/telemetry/summary").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/me", "/api/telemetry/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/recipes", "/api/recipes/merge", "/api/recipes/*/comments", "/api/recipes/*/rate", "/api/recipes/*/report").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/recipes/*", "/api/users/me").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/recipes/*", "/api/recipes/*/comments/*").authenticated()
                        .anyRequest().authenticated()
                )
                .oauth2Login(oauth -> oauth.successHandler(oauth2SuccessHandler))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(rateLimitingFilter, JwtAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        if (!corsAllowedOrigins.isEmpty()) {
            CorsConfiguration config = new CorsConfiguration();
            config.setAllowedOrigins(corsAllowedOrigins);
            config.setAllowedMethods(List.of("GET", "HEAD", "OPTIONS"));
            config.setAllowedHeaders(List.of("Accept", "Content-Type", "Authorization"));
            config.setAllowCredentials(false);
            config.setMaxAge(3600L);
            source.registerCorsConfiguration("/api/**", config);
        }
        return source;
    }

    private static List<String> parseOrigins(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty() && !"*".equals(s))
                .map(s -> s.endsWith("/") ? s.substring(0, s.length() - 1) : s)
                .toList();
    }
}
