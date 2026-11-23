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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * ADR-008: what does the CLIENT see when an AFTER_COMMIT listener fails?
 * The business write is already committed; the response must say so.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AfterCommitListenerFailureIntegrationTest extends AbstractPostgresIntegrationTest {

    @TestConfiguration
    static class FailingListenerConfig {

        @Bean
        FailingListener failingListener() {
            return new FailingListener();
        }
    }

    static class FailingListener {

        @TransactionalEventListener
        public void on(UserRegistered event) {
            throw new IllegalStateException("downstream side effect failed (e.g. welcome email)");
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void failingAfterCommitListenerDoesNotTurnACommittedRegistrationIntoAnError() throws Exception {
        String email = "afc-" + UUID.randomUUID() + "@example.com";

        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", "s3cret1234", "displayName", "A"))))
                .andExpect(status().isCreated());

        // And the write really is committed: the user can log in.
        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "s3cret1234"))))
                .andExpect(status().isOk());
    }
}
