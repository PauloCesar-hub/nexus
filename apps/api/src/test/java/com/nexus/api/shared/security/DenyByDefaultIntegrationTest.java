package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * ROADMAP 1.1 / ADR-005. Instead of testing endpoints one by one, this walks
 * EVERY route Spring MVC has registered, so an endpoint added tomorrow is
 * covered without anyone remembering to write a test for it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class DenyByDefaultIntegrationTest extends AbstractPostgresIntegrationTest {

    /** Pinned on purpose: changing the public surface must fail this test first. */
    private static final Set<String> EXPECTED_PUBLIC_ROUTES = Set.of(
            "POST /auth/register",
            "POST /auth/login");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void everyRegisteredRouteOutsideTheAllowlistRejectsAnonymousCallers() throws Exception {
        List<String> routes = allRoutes();
        assertThat(routes).as("route inventory must not be empty").hasSizeGreaterThan(10);

        Set<String> publicRoutes = new TreeSet<>();
        for (String route : routes) {
            String[] parts = route.split(" ", 2);
            String concretePath = parts[1].replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
            if (PublicEndpoints.isPublic(parts[0], concretePath)) {
                publicRoutes.add(route);
                continue;
            }
            mockMvc.perform(request(HttpMethod.valueOf(parts[0]), concretePath))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("unauthenticated"));
        }

        assertThat(publicRoutes).containsExactlyInAnyOrderElementsOf(EXPECTED_PUBLIC_ROUTES);
    }

    @Test
    void unknownPathIs401ForAnonymousSoRoutesCannotBeMapped() throws Exception {
        mockMvc.perform(get("/does-not-exist")).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownPathGetsPastTheFilterOnceAuthenticated() throws Exception {
        // Security property only: an authenticated caller is not stopped by the
        // filter. The exact status (should be 404) is ROADMAP 1.2 - today the
        // catch-all handler turns NoResourceFoundException into 500.
        int status = mockMvc.perform(get("/does-not-exist").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andReturn().getResponse().getStatus();
        assertThat(status).isNotEqualTo(401);
        assertThat(status / 100).as("must not succeed").isNotEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void healthProbesArePublic(String path) throws Exception {
        // Security property: reachable anonymously and answered BY the health
        // endpoint. 200 vs 503 is infrastructure state (e.g. CI has no Redis,
        // see ROADMAP 1.13), not an access-control question.
        var response = mockMvc.perform(get(path)).andReturn().getResponse();
        assertThat(response.getStatus()).isIn(200, 503);
        assertThat(response.getContentAsString()).contains("\"status\":");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/actuator", "/actuator/info", "/actuator/metrics", "/actuator/prometheus",
            "/actuator/flyway", "/actuator/env", "/actuator/beans", "/actuator/heapdump"})
    void otherActuatorEndpointsAreNeitherPublicNorExposed(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        // Even a logged-in tenant user must not reach them: not exposed at all.
        // (Should be 404; currently 500 because of ROADMAP 1.2 - see above.)
        int status = mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer()))
                .andReturn().getResponse().getStatus();
        assertThat(status / 100).as("must not succeed").isNotEqualTo(2);
    }

    private List<String> allRoutes() {
        List<String> routes = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            RequestMappingInfo info = entry.getKey();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (methods.isEmpty()) {
                    routes.add("GET " + pattern);
                } else {
                    methods.forEach(m -> routes.add(m.name() + " " + pattern));
                }
            }
        }
        return routes;
    }

    private String bearer() throws Exception {
        String email = "dbd-" + UUID.randomUUID() + "@example.com";
        String credentials = objectMapper.writeValueAsString(Map.of(
                "email", email, "password", "s3cret1234", "displayName", "DBD"));
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(credentials))
                .andExpect(status().isCreated());
        String login = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "s3cret1234"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(login);
        return "Bearer " + node.get("accessToken").asText();
    }
}
