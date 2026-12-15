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

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Transactional
class TelemetryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RateLimitingFilter rateLimitingFilter;

    @BeforeEach
    void resetRateLimiter() {
        rateLimitingFilter.reset();
    }

    @Test
    void recordsAnonymousAndAuthenticatedTelemetryEvents() throws Exception {
        // Anonymous event
        String anonPayload = """
                {"videosTrimmed": 2, "secondsSaved": 240.5, "bytesSaved": 102400, "trimMethod": "AUDIO_ANALYZER", "appVersion": "0.6.0"}
                """;
        mockMvc.perform(post("/api/telemetry/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(anonPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("recorded")));

        mockMvc.perform(get("/api/telemetry/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalVideosTrimmed", greaterThanOrEqualTo(2)));

        // Authenticated user event
        MvcResult loginResult = mockMvc.perform(post("/api/auth/dev-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"telemetry@trimdb.local\",\"displayName\":\"TelemetryUser\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString()).get("token").asString();

        String userPayload = """
                {"videosTrimmed": 5, "secondsSaved": 600.0, "bytesSaved": 500000, "trimMethod": "MANUAL", "appVersion": "0.6.0"}
                """;
        mockMvc.perform(post("/api/telemetry/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(userPayload))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/telemetry/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEvents", is(1)))
                .andExpect(jsonPath("$.totalVideosTrimmed", is(5)))
                .andExpect(jsonPath("$.totalSecondsSaved", is(600.0)));
    }

    @Test
    void rejectsInvalidTelemetryPayload() throws Exception {
        mockMvc.perform(post("/api/telemetry/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videosTrimmed\": 0, \"secondsSaved\": 10.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("VALIDATION_FAILED")));

        // Upper-bound anti-abuse validation
        mockMvc.perform(post("/api/telemetry/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videosTrimmed\": 501, \"secondsSaved\": 10.0, \"trimMethod\": \"MANUAL\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("VALIDATION_FAILED")));

        // Cross-field sanity check: secondsSaved cannot exceed 600s per video
        mockMvc.perform(post("/api/telemetry/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videosTrimmed\": 1, \"secondsSaved\": 900.0, \"trimMethod\": \"MANUAL\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("VALIDATION_FAILED")));

        // 24h per-account daily cap enforcement (max 500 videos)
        MvcResult loginResult = mockMvc.perform(post("/api/auth/dev-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"cap-tester@trimdb.local\",\"displayName\":\"CapTester\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString()).get("token").asString();

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/telemetry/events")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"videosTrimmed\": 200, \"secondsSaved\": 2000.0, \"trimMethod\": \"MANUAL\"}"))
                    .andExpect(status().isCreated());
        }
        mockMvc.perform(post("/api/telemetry/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videosTrimmed\": 101, \"secondsSaved\": 1000.0, \"trimMethod\": \"MANUAL\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error", is("TELEMETRY_DAILY_CAP")));
    }
}
