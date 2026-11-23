package com.nexus.api.shared.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.issue.application.service.IssueAccessService;
import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * ROADMAP 1.6. An {@code IllegalArgumentException} thrown from deep inside a
 * library (simulated here by the mocked service) is a server bug: 500 with a
 * generic body. Only {@link DomainValidationException} - our own,
 * user-facing validation - becomes a 400 that echoes its message.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class LibraryExceptionLeakIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String INTERNAL_DETAIL =
            "org.hibernate.internal.SessionImpl: column 'secret_col' of relation \"users\"";

    @MockitoBean
    private IssueAccessService issueAccessService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String bearer;

    @BeforeEach
    void login() throws Exception {
        String email = "leak-" + UUID.randomUUID() + "@example.com";
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of("email", email, "password", "s3cret1234", "displayName", "L"))));
        String login = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "s3cret1234"))))
                .andReturn().getResponse().getContentAsString();
        bearer = "Bearer " + objectMapper.readTree(login).get("accessToken").asText();
    }

    @Test
    void libraryIllegalArgumentExceptionIsA500WithoutItsMessage() throws Exception {
        when(issueAccessService.getForMember(any(), any())).thenThrow(new IllegalArgumentException(INTERNAL_DETAIL));

        String body = mockMvc.perform(get("/issues/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("internal_error"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("hibernate").doesNotContain("secret_col");
    }

    @Test
    void domainValidationExceptionIsA400WithItsUserFacingMessage() throws Exception {
        when(issueAccessService.getForMember(any(), any()))
                .thenThrow(new DomainValidationException("Title must not be blank."));

        mockMvc.perform(get("/issues/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_request"))
                .andExpect(jsonPath("$.message").value("Title must not be blank."));
    }
}
