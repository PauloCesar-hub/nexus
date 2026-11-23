package com.nexus.api.shared.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * ROADMAP 1.2: client mistakes must get a 4xx with our standard body, never a
 * 500 - and never the framework's internal exception message.
 *
 * <p>All requests are authenticated: since ADR-005 anonymous callers are
 * stopped by the filter (401) before any of this logic runs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ClientErrorsIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String bearer;

    @BeforeEach
    void login() throws Exception {
        String email = "ce-" + UUID.randomUUID() + "@example.com";
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "s3cret1234", "displayName", "CE"))))
                .andExpect(status().isCreated());
        String login = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "s3cret1234"))))
                .andReturn().getResponse().getContentAsString();
        bearer = "Bearer " + objectMapper.readTree(login).get("accessToken").asText();
    }

    @Test
    void malformedJsonIs400() throws Exception {
        expectNoLeak(mockMvc.perform(post("/organizations").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("malformed_body")));
    }

    @Test
    void missingBodyIs400() throws Exception {
        mockMvc.perform(post("/organizations").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("malformed_body"));
    }

    @Test
    void wrongJsonTypeIs400() throws Exception {
        // expectedVersion is a long; a string must not reach the domain as a 500.
        expectNoLeak(mockMvc.perform(patch("/issues/" + UUID.randomUUID() + "/status")
                        .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\",\"expectedVersion\":\"abc\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("malformed_body")));
    }

    @Test
    void unsupportedMediaTypeIs415() throws Exception {
        mockMvc.perform(post("/organizations").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.TEXT_PLAIN).content("name=acme"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("unsupported_media_type"));
    }

    @Test
    void wrongMethodIs405WithAllowHeader() throws Exception {
        mockMvc.perform(delete("/organizations/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists(HttpHeaders.ALLOW))
                .andExpect(jsonPath("$.error").value("method_not_allowed"));
    }

    @Test
    void badUuidInPathIs400() throws Exception {
        expectNoLeak(mockMvc.perform(get("/issues/not-a-uuid").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter")));
    }

    @Test
    void unknownPathIs404() throws Exception {
        mockMvc.perform(get("/does-not-exist").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not_found"));
    }

    @Test
    void unacceptableResponseTypeIs406() throws Exception {
        mockMvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, bearer).accept(MediaType.APPLICATION_XML))
                .andExpect(status().isNotAcceptable());
    }

    /** Framework messages name internal classes/libraries - they must never reach the client. */
    private void expectNoLeak(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContainIgnoringCase("jackson")
                .doesNotContain("java.")
                .doesNotContain("com.nexus")
                .doesNotContainIgnoringCase("exception");
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }
}
