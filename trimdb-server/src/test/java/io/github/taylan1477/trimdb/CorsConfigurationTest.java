package io.github.taylan1477.trimdb;

import io.github.taylan1477.trimdb.security.RateLimitingFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "trimdb.cors.allowed-origins=https://taylan1477.github.io"
})
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class CorsConfigurationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private RateLimitingFilter rateLimitingFilter;

    @BeforeEach
    void resetLimiter() {
        rateLimitingFilter.reset();
    }

    @Test
    void allowsConfiguredPortalOriginAndRejectsUnknownOrigins() throws Exception {
        mockMvc.perform(get("/api/health")
                        .header("Origin", "https://taylan1477.github.io"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://taylan1477.github.io"));

        mockMvc.perform(options("/api/recipes")
                        .header("Origin", "https://taylan1477.github.io")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://taylan1477.github.io"));

        mockMvc.perform(get("/api/health")
                        .header("Origin", "https://evil.example"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        mockMvc.perform(options("/api/recipes")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
