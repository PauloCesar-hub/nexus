package com.nexus.api.issue.interfaces.rest;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.identity.interfaces.rest.LoginRequest;
import com.nexus.api.identity.interfaces.rest.RegisterRequest;
import com.nexus.api.organization.interfaces.rest.CreateOrganizationRequest;
import com.nexus.api.project.interfaces.rest.CreateProjectRequest;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * End to end for Issue against real Postgres. The two tests that matter
 * most: (1) the optimistic-locking scenario from project brief section 11,
 * and (2) tenant escape through the full Issue -> Project -> Organization
 * chain.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class IssueControllerIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void secondWriterHoldingAStaleVersionGetsAConflictInsteadOfOverwriting() throws Exception {
        String tokenA = registerAndLogin("lock-a@example.com", "User A");
        String projectId = createProject(tokenA, "lock-org-a", "LOCKA");
        String issueId = createIssue(tokenA, projectId, "Race me");

        // Both "users" read version 0.
        mockMvc.perform(get("/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version", is(0)))
                .andExpect(jsonPath("$.status", is("BACKLOG")));

        // A writes first: version 0 -> 1.
        patchStatus(tokenA, issueId, "IN_PROGRESS", 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version", is(1)))
                .andExpect(jsonPath("$.status", is("IN_PROGRESS")));

        // B still holds version 0: must NOT silently overwrite A.
        patchStatus(tokenA, issueId, "DONE", 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("version_conflict")))
                .andExpect(jsonPath("$.currentVersion", is(1)));

        // A's change survived, and B can retry with the version the 409 reported.
        mockMvc.perform(get("/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(jsonPath("$.status", is("IN_PROGRESS")))
                .andExpect(jsonPath("$.version", is(1)));

        patchStatus(tokenA, issueId, "DONE", 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version", is(2)));
    }

    @Test
    void aMemberOfAnotherOrganizationCannotReadOrChangeThisIssue() throws Exception {
        String ownerToken = registerAndLogin("issue-owner@example.com", "Owner");
        String projectId = createProject(ownerToken, "issue-owner-org", "OWNP");
        String issueId = createIssue(ownerToken, projectId, "Private issue");

        String outsiderToken = registerAndLogin("issue-outsider@example.com", "Outsider");
        createOrganization(outsiderToken, "Outsider Org", "issue-outsider-org");

        mockMvc.perform(get("/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("issue_not_found")));

        patchStatus(outsiderToken, issueId, "DONE", 0)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("issue_not_found")));

        // ...and the outsider's attempt must not have changed anything.
        mockMvc.perform(get("/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(jsonPath("$.status", is("BACKLOG")))
                .andExpect(jsonPath("$.version", is(0)));
    }

    @Test
    void cannotCreateAnIssueInAProjectOfAnotherOrganization() throws Exception {
        String ownerToken = registerAndLogin("create-issue-owner@example.com", "Owner");
        String projectId = createProject(ownerToken, "create-issue-org", "CIORG");

        String outsiderToken = registerAndLogin("create-issue-outsider@example.com", "Outsider");

        String body = objectMapper.writeValueAsString(
                new CreateIssueRequest(UUID.fromString(projectId), "Sneaky", null, null));
        mockMvc.perform(post("/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("project_not_found")));
    }

    @Test
    void invalidStatusAndMissingTokenAreRejected() throws Exception {
        String token = registerAndLogin("bad-status@example.com", "Owner");
        String projectId = createProject(token, "bad-status-org", "BADST");
        String issueId = createIssue(token, projectId, "Whatever");

        patchStatus(token, issueId, "FINISHED", 0)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("invalid_request")));

        mockMvc.perform(get("/issues/" + issueId)).andExpect(status().isUnauthorized());
    }

    // ---- helpers ---------------------------------------------------------

    private org.springframework.test.web.servlet.ResultActions patchStatus(
            String token, String issueId, String status, long expectedVersion) throws Exception {
        String body = objectMapper.writeValueAsString(new ChangeIssueStatusRequest(status, expectedVersion));
        return mockMvc.perform(patch("/issues/" + issueId + "/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private String createIssue(String token, String projectId, String title) throws Exception {
        String body = objectMapper.writeValueAsString(
                new CreateIssueRequest(UUID.fromString(projectId), title, null, null));
        String response = mockMvc.perform(post("/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).get("id").asText();
    }

    private String createProject(String token, String orgSlug, String key) throws Exception {
        String orgId = createOrganization(token, "Org " + orgSlug, orgSlug);
        String body = objectMapper.writeValueAsString(
                new CreateProjectRequest(UUID.fromString(orgId), "Project " + key, key, null));
        String response = mockMvc.perform(post("/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).get("id").asText();
    }

    private String createOrganization(String token, String name, String slug) throws Exception {
        String body = objectMapper.writeValueAsString(new CreateOrganizationRequest(name, slug));
        String response = mockMvc.perform(post("/organizations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).get("id").asText();
    }

    private String registerAndLogin(String email, String displayName) throws Exception {
        String registerBody = objectMapper.writeValueAsString(new RegisterRequest(email, "s3cret123", displayName));
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isCreated());

        String loginBody = objectMapper.writeValueAsString(new LoginRequest(email, "s3cret123"));
        String loginResponse = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(loginResponse).get("accessToken").asText();
    }
}
