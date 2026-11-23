package com.nexus.api.identity.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * ROADMAP 1.4, measured with the real BCrypt hasher. The deterministic
 * guarantee ("exactly one hash comparison per path") lives in
 * {@code LoginServiceTest}; this test checks the property it exists for.
 *
 * <p>Robust on noisy CI by design: compares MEDIANS of many samples, and the
 * threshold is a ratio far from both outcomes (before the fix the ratio was
 * a few percent - BCrypt dominates everything else by ~40x; after, ~1.0).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class LoginTimingIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(LoginTimingIntegrationTest.class);
    private static final int SAMPLES = 15;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void unknownEmailTakesAboutAsLongAsAWrongPassword() throws Exception {
        String email = "timing-" + UUID.randomUUID() + "@example.com";
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "s3cret1234", "displayName", "T"))))
                .andExpect(status().isCreated());

        // Warm up JIT, connection pool and BCrypt code paths for both cases.
        for (int i = 0; i < 5; i++) {
            login(email, "wrong-password");
            login("nobody-" + UUID.randomUUID() + "@example.com", "wrong-password");
        }

        long[] wrongPassword = new long[SAMPLES];
        long[] unknownEmail = new long[SAMPLES];
        for (int i = 0; i < SAMPLES; i++) {
            wrongPassword[i] = login(email, "wrong-password");
            unknownEmail[i] = login("nobody-" + UUID.randomUUID() + "@example.com", "wrong-password");
        }

        double ratio = (double) median(unknownEmail) / median(wrongPassword);
        log.info("Login timing medians: wrong password {} us, unknown email {} us, ratio {}",
                median(wrongPassword) / 1000, median(unknownEmail) / 1000, String.format("%.2f", ratio));

        assertThat(ratio).as("unknown-email / wrong-password median time").isBetween(0.5, 2.0);
    }

    private long login(String email, String password) throws Exception {
        String body = json(Map.of("email", email, "password", password));
        long start = System.nanoTime();
        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        return System.nanoTime() - start;
    }

    private static long median(long[] values) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }
}
