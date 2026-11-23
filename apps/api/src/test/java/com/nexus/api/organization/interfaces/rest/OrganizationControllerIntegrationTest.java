package com.nexus.api.organization.interfaces.rest;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.identity.interfaces.rest.LoginRequest;
import com.nexus.api.identity.interfaces.rest.RegisterRequest;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Covers the Organization bounded context end to end, most importantly the
 * tenant-escape scenario explicitly called for by project brief section 10:
 * a user with a perfectly valid token, belonging to a DIFFERENT
 * organization, must not be able to read an organization they're not a
 * member of.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class OrganizationControllerIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void creatorCanCreateAndThenReadTheirOwnOrganization() throws Exception {
        String tokenA = registerAndLogin("owner-a@example.com", "Owner A");

        String createBody = objectMapper.writeValueAsString(new CreateOrganizationRequest("Acme Corp", "acme-corp"));
        MvcResult createResult = mockMvc.perform(post("/organizations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.slug", is("acme-corp")))
                .andReturn();

        String orgId = objectMapper
                .readTree(createResult.getResponse().getContentAsString())
                .get("id")
                .asText();

        mockMvc.perform(get("/organizations/" + orgId).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("Acme Corp")))
                .andExpect(jsonPath("$.createdAt", notNullValue()));
    }

    @Test
    void aUserFromAnotherOrganizationCannotReadThisOneEvenWithAValidToken() throws Exception {
        String tokenOwner = registerAndLogin("owner-escape@example.com", "Owner");
        String tokenOutsider = registerAndLogin("outsider-escape@example.com", "Outsider");

        String createBody =
                objectMapper.writeValueAsString(new CreateOrganizationRequest("Private Co", "private-co-escape"));
        MvcResult createResult = mockMvc.perform(post("/organizations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenOwner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();

        String orgId = objectMapper
                .readTree(createResult.getResponse().getContentAsString())
                .get("id")
                .asText();

        // The outsider's token is entirely valid - they're just not a
        // member of THIS organization. This must be indistinguishable from
        // "this org id doesn't exist": 404, not 403, not a 200 with someone
        // else's data.
        mockMvc.perform(get("/organizations/" + orgId).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenOutsider))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("organization_not_found")));
    }

    @Test
    void unauthenticatedRequestIsRejectedBeforeAnyTenantCheck() throws Exception {
        mockMvc.perform(get("/organizations/" + java.util.UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("unauthenticated")));
    }

    @Test
    void requestingANonexistentOrganizationLooksIdenticalToAnUnauthorizedOne() throws Exception {
        String token = registerAndLogin("lookup-owner@example.com", "Owner");

        mockMvc.perform(get("/organizations/" + java.util.UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("organization_not_found")));
    }

    @Test
    void creatingWithADuplicateSlugReturnsConflict() throws Exception {
        String token = registerAndLogin("dup-owner@example.com", "Owner");
        String body = objectMapper.writeValueAsString(new CreateOrganizationRequest("First", "dup-slug"));

        mockMvc.perform(post("/organizations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/organizations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("slug_already_in_use")));
    }

    @Test
    void creatingWithAMalformedSlugFailsDomainValidation() throws Exception {
        String token = registerAndLogin("badslug-owner@example.com", "Owner");
        String body = objectMapper.writeValueAsString(new CreateOrganizationRequest("Bad Slug Co", "Not A Slug!!"));

        mockMvc.perform(post("/organizations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("invalid_request")));
    }

    @Test
    void creatingWithoutAuthenticationIsRejected() throws Exception {
        String body = objectMapper.writeValueAsString(new CreateOrganizationRequest("No Auth Co", "no-auth-co"));

        mockMvc.perform(post("/organizations").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
    }

    private String registerAndLogin(String email, String displayName) throws Exception {
        String registerBody = objectMapper.writeValueAsString(new RegisterRequest(email, "s3cret123", displayName));
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isCreated());

        String loginBody = objectMapper.writeValueAsString(new LoginRequest(email, "s3cret123"));
        String loginResponse = mockMvc.perform(
                        post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(loginResponse).get("accessToken").asText();
    }
}
