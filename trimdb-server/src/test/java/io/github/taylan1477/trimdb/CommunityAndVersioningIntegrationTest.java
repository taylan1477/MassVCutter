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
import tools.jackson.databind.ObjectMapper;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Transactional
class CommunityAndVersioningIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private RateLimitingFilter rateLimitingFilter;

    @BeforeEach
    void resetLimiter() {
        rateLimitingFilter.reset();
    }

    private String loginAndGetToken(String email, String name) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/dev-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"displayName\":\"" + name + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asString();
    }

    private long createRecipe(String token, String series, int epNum) throws Exception {
        String payload = """
                {
                  "series": "%s",
                  "description": "Initial",
                  "episodes": [{"ep": %d, "duration": 1430.0, "introStart": 0.0, "introEnd": 90.0}]
                }
                """.formatted(series, epNum);
        MvcResult res = mockMvc.perform(post("/api/recipes")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    @Test
    void recipeUpdateSnapshotsVersionAndEnforcesOwnershipOnUpdateAndDelete() throws Exception {
        String ownerToken = loginAndGetToken("owner@trimdb.local", "Owner");
        String otherToken = loginAndGetToken("other@trimdb.local", "Other");
        long recipeId = createRecipe(ownerToken, "Frieren", 1);

        String updatePayload = """
                {
                  "series": "Frieren S1",
                  "description": "Updated timings",
                  "changeNote": "Adjusted intro end",
                  "episodes": [
                    {"ep": 1, "duration": 1430.0, "introStart": 0.0, "introEnd": 92.0},
                    {"ep": 2, "duration": 1435.0, "introStart": 0.0, "introEnd": 90.0}
                  ]
                }
                """;

        // Non-owner cannot update
        mockMvc.perform(put("/api/recipes/" + recipeId)
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isForbidden());

        // Owner updates -> version bumps to 2, V1 snapshot saved
        mockMvc.perform(put("/api/recipes/" + recipeId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version", is(2)))
                .andExpect(jsonPath("$.episodeCount", is(2)));

        mockMvc.perform(get("/api/recipes/" + recipeId + "/versions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].versionNumber", is(1)))
                .andExpect(jsonPath("$[0].changeNote", is("Adjusted intro end")));

        // Non-owner cannot delete
        mockMvc.perform(delete("/api/recipes/" + recipeId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isForbidden());

        // Owner deletes -> 204
        mockMvc.perform(delete("/api/recipes/" + recipeId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/recipes/" + recipeId))
                .andExpect(status().isNotFound());
    }

    @Test
    void commentsAndRecipeMergeWorkWithOwnershipChecks() throws Exception {
        String tokenA = loginAndGetToken("alice@trimdb.local", "Alice");
        String tokenB = loginAndGetToken("bob@trimdb.local", "Bob");

        long r1 = createRecipe(tokenA, "Arc 1", 1);
        long r2 = createRecipe(tokenB, "Arc 2", 2);

        // Add comment
        MvcResult commentRes = mockMvc.perform(post("/api/recipes/" + r1 + "/comments")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Works great on BluRay!\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.authorName", is("Bob")))
                .andReturn();
        long commentId = objectMapper.readTree(commentRes.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(get("/api/recipes/" + r1 + "/comments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].body", is("Works great on BluRay!")));

        // Alice cannot delete Bob's comment
        mockMvc.perform(delete("/api/recipes/" + r1 + "/comments/" + commentId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isForbidden());

        // Bob deletes own comment
        mockMvc.perform(delete("/api/recipes/" + r1 + "/comments/" + commentId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNoContent());

        // Alice cannot merge Bob's recipe r2 (ownership enforcement)
        String unauthorizedMergePayload = """
                {
                  "sourceRecipeIds": [%d, %d],
                  "series": "Stolen Arc",
                  "description": "Cross-user merge attempt"
                }
                """.formatted(r1, r2);
        mockMvc.perform(post("/api/recipes/merge")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unauthorizedMergePayload))
                .andExpect(status().isForbidden());

        // Alice creates her own second recipe r3 and merges r1 + r3 cleanly
        long r3 = createRecipe(tokenA, "Arc 2 (Alice)", 2);
        String mergePayload = """
                {
                  "sourceRecipeIds": [%d, %d],
                  "series": "Combined Arcs",
                  "description": "Merged episodes 1 and 2"
                }
                """.formatted(r1, r3);
        mockMvc.perform(post("/api/recipes/merge")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergePayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.series", is("Combined Arcs")))
                .andExpect(jsonPath("$.episodeCount", is(2)));
    }
}
