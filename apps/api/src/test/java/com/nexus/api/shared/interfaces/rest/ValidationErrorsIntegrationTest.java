package com.nexus.api.shared.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * ROADMAP 1.14. Validation errors must not depend on the server's OS locale
 * or the client's Accept-Language, must carry a stable machine code, and
 * must list every violation in a deterministic order.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ValidationErrorsIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String bearer;

    @BeforeEach
    void login() throws Exception {
        String email = "val-" + UUID.randomUUID() + "@example.com";
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of("email", email, "password", "s3cret1234", "displayName", "V"))));
        String login = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "s3cret1234"))))
                .andReturn().getResponse().getContentAsString();
        bearer = "Bearer " + objectMapper.readTree(login).get("accessToken").asText();
    }

    @Test
    void errorsAreStableCodesWithEnglishMessagesWhateverTheClientLanguage() throws Exception {
        JsonNode portuguese = createOrganization("{}", "pt-BR");
        JsonNode german = createOrganization("{}", "de-DE");
        JsonNode none = createOrganization("{}", null);

        assertThat(portuguese.get("error").asText()).isEqualTo("validation_failed");
        assertThat(portuguese.get("fieldErrors")).isEqualTo(objectMapper.readTree("""
                [
                  {"field": "name", "code": "NotBlank", "message": "must not be blank"},
                  {"field": "slug", "code": "NotBlank", "message": "must not be blank"}
                ]"""));
        assertThat(german).isEqualTo(portuguese);
        assertThat(none).isEqualTo(portuguese);
    }

    @Test
    void severalViolationsOnOneFieldAreAllReportedInAStableOrder() throws Exception {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 10; i++) {
            JsonNode body = register("   ");   // blank AND not an email
            JsonNode email = body.get("fieldErrors");
            assertThat(email.findValuesAsText("code")).containsExactly("Email", "NotBlank");
            seen.add(email.toString());
        }
        assertThat(seen).as("identical every time").hasSize(1);
    }

    private JsonNode createOrganization(String json, String language) throws Exception {
        var request = post("/organizations").header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json);
        if (language != null) {
            request.header(HttpHeaders.ACCEPT_LANGUAGE, language);
        }
        return withoutTimestamp(mockMvc.perform(request).andReturn().getResponse().getContentAsString());
    }

    private JsonNode register(String email) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("email", email, "password", "s3cret1234", "displayName", "X"));
        return withoutTimestamp(mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "pt-BR").content(body))
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode withoutTimestamp(String body) throws Exception {
        ObjectNode node = (ObjectNode) objectMapper.readTree(body);
        node.remove("timestamp");
        return node;
    }
}
