package io.github.taylan1477.trimdb;

import io.github.taylan1477.trimdb.dto.UserProfileDto;
import io.github.taylan1477.trimdb.security.DesktopOAuthCodeStore;
import io.github.taylan1477.trimdb.security.RateLimitingFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Transactional
class AuthAndRecipeSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RateLimitingFilter rateLimitingFilter;

    @Autowired
    private DesktopOAuthCodeStore oauthCodeStore;

    @BeforeEach
    void resetRateLimiter() {
        rateLimitingFilter.reset();
    }

    @Test
    void healthAndAuthConfigEndpointsArePublic() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("UP")));

        mockMvc.perform(get("/api/auth/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.devLoginEnabled", is(true)));
    }

    @Test
    void unauthenticatedRecipeCreateReturns401Json() throws Exception {
        String validPayload = """
                {
                  "series": "Cowboy Bebop",
                  "episodes": [{"ep": 1, "duration": 1440.0, "introStart": 0.0, "introEnd": 90.0}]
                }
                """;

        mockMvc.perform(post("/api/recipes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("UNAUTHORIZED")));
    }

    @Test
    void devLoginMintsJwtAndAllowsValidatedRecipeCreation() throws Exception {
        String loginJson = """
                {"email":"tester@trimdb.local","displayName":"Tester"}
                """;
        MvcResult loginResult = mockMvc.perform(post("/api/auth/dev-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email", is("tester@trimdb.local")))
                .andReturn();

        JsonNode loginNode = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String token = loginNode.get("token").asString();
        long userId = loginNode.get("user").get("id").asLong();

        mockMvc.perform(get("/api/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName", is("Tester")));

        // Validation error check: blank series & invalid intro range
        String invalidPayload = """
                {
                  "series": "",
                  "episodes": [{"ep": 1, "duration": 1440.0, "introStart": 100.0, "introEnd": 50.0}]
                }
                """;
        mockMvc.perform(post("/api/recipes")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("VALIDATION_FAILED")));

        // Valid creation check
        String validPayload = """
                {
                  "series": "Steins;Gate",
                  "description": "Season 1",
                  "episodes": [{"ep": 1, "duration": 1430.0, "introStart": 0.0, "introEnd": 90.0, "outroStart": 1340.0, "outroEnd": 1430.0}]
                }
                """;
        MvcResult createResult = mockMvc.perform(post("/api/recipes")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.series", is("Steins;Gate")))
                .andExpect(jsonPath("$.ownerUserId", is((int) userId)))
                .andReturn();

        long recipeId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asLong();
        mockMvc.perform(get("/api/recipes/" + recipeId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series", is("Steins;Gate")));
    }

    @Test
    void googleStartRejectsNonLoopbackRedirectUri() throws Exception {
        mockMvc.perform(get("/api/auth/google/start")
                        .param("redirect_uri", "https://evil.com/callback"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("INVALID_REDIRECT_URI")));
    }

    @Test
    void pkceAuthCodeExchangeIsSingleUseAndVerifiesVerifier() throws Exception {
        String verifier = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-abc";
        String challenge = DesktopOAuthCodeStore.sha256Base64Url(verifier);
        UserProfileDto profile = new UserProfileDto(99L, "pkce@test.local", "PKCE User", null, "USER");
        String code = oauthCodeStore.issueCode("jwt-pkce-test", profile, challenge);

        // Wrong verifier is rejected and consumes the single-use code
        mockMvc.perform(post("/api/auth/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"codeVerifier\":\"wrong-verifier-value-that-is-over-43-characters-long\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("INVALID_CODE")));

        // Valid code + matching verifier succeeds once, replay fails
        String code2 = oauthCodeStore.issueCode("jwt-pkce-test-2", profile, challenge);
        mockMvc.perform(post("/api/auth/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code2 + "\",\"codeVerifier\":\"" + verifier + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token", is("jwt-pkce-test-2")))
                .andExpect(jsonPath("$.user.displayName", is("PKCE User")));

        mockMvc.perform(post("/api/auth/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code2 + "\",\"codeVerifier\":\"" + verifier + "\"}"))
                .andExpect(status().isUnauthorized());
    }
}
