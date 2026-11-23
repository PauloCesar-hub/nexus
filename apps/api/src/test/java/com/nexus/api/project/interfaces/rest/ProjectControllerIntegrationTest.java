package com.nexus.api.project.interfaces.rest;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.identity.interfaces.rest.LoginRequest;
import com.nexus.api.identity.interfaces.rest.RegisterRequest;
import com.nexus.api.organization.interfaces.rest.CreateOrganizationRequest;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Covers Project end to end, most importantly the cross-context
 * tenant-escape scenario: a user who is a member of a DIFFERENT
 * organization - not a member of no organization, an actual member
 * elsewhere - must not be able to read a project belonging to an
 * organization they're not in. This is the scenario
 * {@code ProjectAccessService} exists to prevent.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ProjectControllerIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void ownerCanCreateAndReadAProjectInTheirOwnOrganization() throws Exception {
        String token = registerAndLogin("proj-owner@example.com", "Owner");
        String orgId = createOrganization(token, "Org For Projects", "org-for-projects");

        String createBody = objectMapper.writeValueAsString(
                new CreateProjectRequest(UUID.fromString(orgId), "Nexus", "nexus", "The platform itself"));
        MvcResult createResult = mockMvc.perform(post("/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.key", is("NEXUS")))
                .andReturn();

        String projectId = objectMapper
                .readTree(createResult.getResponse().getContentAsString())
                .get("id")
                .asText();

        mockMvc.perform(get("/projects/" + projectId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("Nexus")))
                .andExpect(jsonPath("$.description", is("The platform itself")))
                .andExpect(jsonPath("$.createdAt", notNullValue()));
    }

    @Test
    void aMemberOfADifferentOrganizationCannotReadThisProjectEvenWithAValidTokenAndARealOrg() throws Exception {
        String ownerToken = registerAndLogin("proj-owner-escape@example.com", "Owner");
        String ownerOrgId = createOrganization(ownerToken, "Owner Org", "owner-org-escape");

        String createBody = objectMapper.writeValueAsString(
                new CreateProjectRequest(UUID.fromString(ownerOrgId), "Secret Project", "SECRET", null));
        MvcResult createResult = mockMvc.perform(post("/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();
        String projectId = objectMapper
                .readTree(createResult.getResponse().getContentAsString())
                .get("id")
                .asText();

        // The outsider is not a drifter with no organization - they own a
        // REAL, different organization. Their token is entirely valid.
        // They must still get exactly the same 404 a nonexistent project id
        // would produce.
        String outsiderToken = registerAndLogin("proj-outsider-escape@example.com", "Outsider");
        createOrganization(outsiderToken, "Outsider Org", "outsider-org-escape");

        mockMvc.perform(get("/projects/" + projectId).header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("project_not_found")));
    }

    @Test
    void cannotCreateAProjectInAnOrganizationYouAreNotAMemberOf() throws Exception {
        String ownerToken = registerAndLogin("create-owner@example.com", "Owner");
        String orgId = createOrganization(ownerToken, "Some Org", "some-org-create-guard");

        String outsiderToken = registerAndLogin("create-outsider@example.com", "Outsider");

        String createBody = objectMapper.writeValueAsString(
                new CreateProjectRequest(UUID.fromString(orgId), "Sneaky Project", "SNEAKY", null));

        mockMvc.perform(post("/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("organization_not_found")));
    }

    @Test
    void duplicateProjectKeyWithinTheSameOrgReturnsConflict() throws Exception {
        String token = registerAndLogin("dup-key-owner@example.com", "Owner");
        String orgId = createOrganization(token, "Dup Key Org", "dup-key-org");

        String body = objectMapper.writeValueAsString(
                new CreateProjectRequest(UUID.fromString(orgId), "First", "DUP", null));

        mockMvc.perform(post("/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("project_key_already_in_use")));
    }

    @Test
    void malformedKeyFailsDomainValidation() throws Exception {
        String token = registerAndLogin("badkey-owner@example.com", "Owner");
        String orgId = createOrganization(token, "Bad Key Org", "bad-key-org");

        String body = objectMapper.writeValueAsString(
                new CreateProjectRequest(UUID.fromString(orgId), "Bad Key Project", "not-a-key!!", null));

        mockMvc.perform(post("/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("invalid_request")));
    }

    @Test
    void requestingANonexistentProjectIsUnauthorizedWithoutAToken() throws Exception {
        mockMvc.perform(get("/projects/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
    }

    private String createOrganization(String token, String name, String slug) throws Exception {
        String body = objectMapper.writeValueAsString(new CreateOrganizationRequest(name, slug));
        MvcResult result = mockMvc.perform(post("/organizations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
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
