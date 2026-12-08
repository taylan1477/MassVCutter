package io.github.taylan1477.trimdb;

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

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Transactional
class ProfileAndLeaderboardIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private RateLimitingFilter rateLimitingFilter;

    @BeforeEach
    void resetLimiter() {
        rateLimitingFilter.reset();
    }

    @Test
    void profileUpdatesValidateAvatarUrlAndPublicProfileOmitsEmail() throws Exception {
        MvcResult loginRes = mockMvc.perform(post("/api/auth/dev-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"curator@trimdb.local\",\"displayName\":\"Curator\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode node = objectMapper.readTree(loginRes.getResponse().getContentAsString());
        String token = node.get("token").asString();
        long userId = node.get("user").get("id").asLong();

        // Reject unsafe javascript: avatarUrl
        mockMvc.perform(put("/api/users/me")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Curator\",\"avatarUrl\":\"javascript:alert(1)\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("VALIDATION_FAILED")));

        // Valid update
        mockMvc.perform(put("/api/users/me")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Archive Master Taylan\",\"bio\":\"Anime archivist\",\"avatarUrl\":\"https://example.com/a.png\",\"customTitle\":\"Archivist\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName", is("Archive Master Taylan")));

        // Create a recipe and record telemetry so user appears on both leaderboards
        mockMvc.perform(post("/api/recipes")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"series\":\"Vinland Saga\",\"episodes\":[{\"ep\":1,\"duration\":1440.0,\"introStart\":0.0,\"introEnd\":90.0}]}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/telemetry/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videosTrimmed\":12,\"secondsSaved\":1080.0,\"trimMethod\":\"AUDIO_ANALYZER\"}"))
                .andExpect(status().isCreated());

        MvcResult profileRes = mockMvc.perform(get("/api/users/" + userId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName", is("Archive Master Taylan")))
                .andExpect(jsonPath("$.recipeCount", is(1)))
                .andExpect(jsonPath("$.totalVideosTrimmed", is(12)))
                .andReturn();
        assertFalse(profileRes.getResponse().getContentAsString().contains("curator@trimdb.local"),
                "Public profile must never expose user email");

        mockMvc.perform(get("/api/leaderboard/creators?limit=10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(1))));

        mockMvc.perform(get("/api/leaderboard/trimmers?limit=10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(1))));
    }
}
