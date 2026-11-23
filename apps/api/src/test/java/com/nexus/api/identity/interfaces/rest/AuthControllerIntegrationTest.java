package com.nexus.api.identity.interfaces.rest;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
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
 * End-to-end coverage of the auth flow through real Spring MVC + real
 * Postgres (Testcontainers) + real BCrypt. Deliberately not mocking any
 * layer - this is the test that would have caught, e.g., the
 * {@code EmailAttributeConverter} not being picked up, or a Flyway
 * migration/entity mapping mismatch.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AuthControllerIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void registerThenLoginSucceeds() throws Exception {
        var registerBody = objectMapper.writeValueAsString(
                new RegisterRequest("new-user@example.com", "s3cret123", "New User"));

        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email", is("new-user@example.com")))
                .andExpect(jsonPath("$.id", notNullValue()));

        var loginBody = objectMapper.writeValueAsString(new LoginRequest("new-user@example.com", "s3cret123"));

        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken", notNullValue()))
                .andExpect(jsonPath("$.tokenType", is("Bearer")));
    }

    @Test
    void registeringTheSameEmailTwiceReturnsConflict() throws Exception {
        var body = objectMapper.writeValueAsString(
                new RegisterRequest("duplicate@example.com", "s3cret123", "First"));

        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("email_already_in_use")));
    }

    @Test
    void loginWithWrongPasswordReturnsUnauthorizedWithGenericMessage() throws Exception {
        var registerBody = objectMapper.writeValueAsString(
                new RegisterRequest("wrongpass@example.com", "correct-password", "Someone"));
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isCreated());

        var loginBody = objectMapper.writeValueAsString(new LoginRequest("wrongpass@example.com", "wrong-password"));
        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("invalid_credentials")));
    }

    @Test
    void loginWithUnknownEmailReturnsSameGenericUnauthorized() throws Exception {
        var loginBody = objectMapper.writeValueAsString(new LoginRequest("nobody@example.com", "whatever123"));
        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("invalid_credentials")));
    }

    @Test
    void registerWithShortPasswordFailsValidation() throws Exception {
        var body = objectMapper.writeValueAsString(new RegisterRequest("short@example.com", "abc", "Someone"));

        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                // ADR-007: password rules live in the domain (PlainPassword), not the DTO.
                .andExpect(jsonPath("$.error", is("invalid_password")))
                .andExpect(jsonPath("$.message", is("Password must be at least 8 characters.")));
    }

    @Test
    void refreshAndLogoutAreExplicitStubsNotImplemented() throws Exception {
        // ADR-005: unimplemented endpoints are not public - anonymous gets 401.
        mockMvc.perform(post("/auth/refresh")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/auth/logout")).andExpect(status().isUnauthorized());

        var registerBody = objectMapper.writeValueAsString(
                new RegisterRequest("stub-check@example.com", "s3cret123", "Stub"));
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isCreated());
        var loginBody = objectMapper.writeValueAsString(new LoginRequest("stub-check@example.com", "s3cret123"));
        String token = objectMapper.readTree(mockMvc.perform(
                        post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody))
                .andReturn().getResponse().getContentAsString()).get("accessToken").asText();

        mockMvc.perform(post("/auth/refresh").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotImplemented());
        mockMvc.perform(post("/auth/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotImplemented());
    }
}
