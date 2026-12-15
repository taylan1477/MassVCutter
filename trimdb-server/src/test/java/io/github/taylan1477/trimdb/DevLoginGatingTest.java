package io.github.taylan1477.trimdb;

import io.github.taylan1477.trimdb.security.RateLimitingFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DevLoginGatingTest {

    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    class DefaultProfileTests {

        @Autowired private MockMvc mockMvc;
        @Autowired private RateLimitingFilter rateLimitingFilter;

        @BeforeEach
        void resetLimiter() {
            rateLimitingFilter.reset();
        }

        @Test
        void devLoginIsDisabledByDefaultWithoutDevProfile() throws Exception {
            mockMvc.perform(get("/api/auth/config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.devLoginEnabled", is(false)));

            mockMvc.perform(post("/api/auth/dev-login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"a@b.com\",\"displayName\":\"User\"}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error", is("DEV_LOGIN_DISABLED")));
        }
    }

    @Nested
    @SpringBootTest(properties = {
            "spring.datasource.password=${SPRING_DATASOURCE_PASSWORD:password}",
            "trimdb.auth.jwt-secret=test-prod-secret-key-with-at-least-32-bytes!!"
    })
    @AutoConfigureMockMvc
    @ActiveProfiles("prod")
    class ProdProfileTests {

        @Autowired private MockMvc mockMvc;
        @Autowired private RateLimitingFilter rateLimitingFilter;

        @BeforeEach
        void resetLimiter() {
            rateLimitingFilter.reset();
        }

        @Test
        void devLoginIsStrictlyDisabledInProdProfile() throws Exception {
            mockMvc.perform(get("/api/auth/config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.devLoginEnabled", is(false)));

            mockMvc.perform(post("/api/auth/dev-login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"a@b.com\",\"displayName\":\"User\"}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error", is("DEV_LOGIN_DISABLED")));
        }
    }
}
