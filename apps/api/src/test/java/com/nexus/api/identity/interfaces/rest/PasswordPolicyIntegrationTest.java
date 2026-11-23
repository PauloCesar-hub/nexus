package com.nexus.api.identity.interfaces.rest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * ROADMAP 1.5 + ADR-007 end to end, with the real BCrypt encoder.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class PasswordPolicyIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    /** BCrypt ignores everything after byte 72: a longer input must NOT log in. */
    @Test
    void loginWithExtraCharactersBeyondTheBcryptLimitIsRejected() throws Exception {
        String email = email();
        String password72 = "a".repeat(64) + "Bb1!Cc2@";   // exactly 72 ASCII bytes
        register(email, password72).andExpect(status().isCreated());

        login(email, password72).andExpect(status().isOk());
        login(email, password72 + "anything").andExpect(status().isUnauthorized());
    }

    /** Same visible password typed on two devices (composed vs decomposed accents). */
    @Test
    void accentsTypedDifferentlyStillLogIn() throws Exception {
        String email = email();
        register(email, "Café com pão 1").andExpect(status().isCreated());      // NFC: é, ã

        login(email, "Café com pão 1").andExpect(status().isOk());             // NFD: e + ́, a + ̃
    }

    @Test
    void accentedPasswordOverTheByteLimitIsAClearValidationError() throws Exception {
        // 37 x 'é' = 37 characters but 74 bytes in UTF-8.
        register(email(), "é".repeat(37))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_password"));
    }

    @Test
    void accentedPasswordExactlyAtTheByteLimitIsAccepted() throws Exception {
        register(email(), "é".repeat(36)).andExpect(status().isCreated());   // 72 bytes
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "senha😀forte",          // 😀
            "senha❤️forte",          // ❤️ (BMP symbol + variation selector)
            "senha👍🏽ok",  // 👍🏽 (skin tone modifier)
            "senha🇧🇷ok",  // 🇧🇷 (regional indicators)
            "senha​oculta",               // zero-width space
            "senha forte",                // no-break space (copy-paste)
            " senhaforte",                     // leading space
            "senhaforte "                      // trailing space
    })
    void problematicCharactersAreRejectedAtRegistration(String password) throws Exception {
        register(email(), password)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_password"));
    }

    private ResultActions register(String email, String password) throws Exception {
        return mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of("email", email, "password", password, "displayName", "P"))));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private static String email() {
        return "pw-" + UUID.randomUUID() + "@example.com";
    }
}
