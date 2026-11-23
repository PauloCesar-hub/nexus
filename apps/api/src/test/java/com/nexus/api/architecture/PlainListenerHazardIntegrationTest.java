package com.nexus.api.architecture;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.identity.domain.event.UserRegistered;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Evidence for the hazard {@link EventListenerRules} forbids in production
 * code: a plain {@code @EventListener} runs inside the business transaction,
 * so a failing side effect rolls back the user's registration.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class PlainListenerHazardIntegrationTest extends AbstractPostgresIntegrationTest {

    @TestConfiguration
    static class PlainFailingListenerConfig {

        @Bean
        PlainFailingListener plainFailingListener() {
            return new PlainFailingListener();
        }
    }

    static class PlainFailingListener {

        @EventListener
        public void on(UserRegistered event) {
            throw new IllegalStateException("downstream side effect failed");
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void plainListenerFailureRollsBackTheRegistration() throws Exception {
        String email = "hazard-" + UUID.randomUUID() + "@example.com";

        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", "s3cret1234", "displayName", "H"))))
                .andExpect(status().isInternalServerError());

        // The user was never stored: a side effect destroyed the business write.
        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "s3cret1234"))))
                .andExpect(status().isUnauthorized());
    }
}
