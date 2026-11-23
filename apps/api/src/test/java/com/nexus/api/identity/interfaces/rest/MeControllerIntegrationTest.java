package com.nexus.api.identity.interfaces.rest;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Covers the "Authentication → Identity" leg of the pipeline end to end
 * (project brief, section 10): register → login → use the token → get your
 * own identity back. Also covers the rejection paths, which matter just as
 * much as the happy path for anything gatekeeping a resource.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class MeControllerIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void meWithoutTokenIsRejected() throws Exception {
        mockMvc.perform(get("/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("unauthenticated")));
    }

    @Test
    void meWithGarbageTokenIsRejectedByTheFilterItself() throws Exception {
        mockMvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-real-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("invalid_token")));
    }

    @Test
    void meWithValidTokenReturnsTheCallersOwnIdentity() throws Exception {
        var registerBody = objectMapper.writeValueAsString(
                new RegisterRequest("me-flow@example.com", "s3cret123", "Me Flow"));
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isCreated());

        var loginBody = objectMapper.writeValueAsString(new LoginRequest("me-flow@example.com", "s3cret123"));
        String loginResponse = mockMvc.perform(
                        post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String accessToken = objectMapper.readTree(loginResponse).get("accessToken").asText();

        mockMvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email", is("me-flow@example.com")))
                .andExpect(jsonPath("$.displayName", is("Me Flow")))
                .andExpect(jsonPath("$.userId", notNullValue()));
    }

    // --- ADR-009

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void issuedTokenCarriesNoPersonalDataButMeStillReturnsIt() throws Exception {
        String token = registerAndLogin("pii-check@example.com", "Pii Person");

        String payload = new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(payload)
                .doesNotContain("pii-check@example.com").doesNotContain("Pii Person");

        mockMvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email", is("pii-check@example.com")))
                .andExpect(jsonPath("$.displayName", is("Pii Person")));
    }

    @Test
    void validTokenOfADeactivatedUserIsUnauthenticatedOnMe() throws Exception {
        String token = registerAndLogin("deactivated@example.com", "Gone Soon");
        jdbc.update("UPDATE users SET is_active = false WHERE email = ?", "deactivated@example.com");

        mockMvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    private String registerAndLogin(String email, String displayName) throws Exception {
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(email, "s3cret123", displayName))))
                .andExpect(status().isCreated());
        String login = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, "s3cret123"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(login).get("accessToken").asText();
    }
}

