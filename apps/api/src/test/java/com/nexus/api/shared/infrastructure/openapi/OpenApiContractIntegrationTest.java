package com.nexus.api.shared.infrastructure.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.shared.security.PublicEndpoints;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The versioned API contract (ADR-051): the spec generated from the controllers must equal
 * {@code docs/api/openapi.json}. A change to the API fails CI until the contract is
 * regenerated ({@code NEXUS_OPENAPI_WRITE=true}) - with a version bump, MAJOR if anything
 * a client could be using disappeared - and reviewed in the same PR.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties = "springdoc.api-docs.enabled=true")
class OpenApiContractIntegrationTest extends AbstractPostgresIntegrationTest {

    static final Path CONTRACT = Path.of("..", "..", "docs", "api", "openapi.json");
    private static final JsonMapper PRETTY = JsonMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();
    private static final Set<String> METHODS = Set.of("get", "put", "post", "delete", "patch");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void theGeneratedSpecIsTheCommittedContract() throws Exception {
        JsonNode generated = generated();
        String actual = canonical(generated);
        boolean write = "true".equals(System.getenv("NEXUS_OPENAPI_WRITE"));
        String committed = Files.exists(CONTRACT) ? Files.readString(CONTRACT, StandardCharsets.UTF_8) : null;

        if (write) {
            if (committed != null && !committed.equals(actual)) {
                JsonNode before = objectMapper.readTree(committed);
                assertVersionBumped(before, generated);
            }
            Files.writeString(CONTRACT, actual, StandardCharsets.UTF_8);
            return;
        }
        assertThat(committed).as("docs/api/openapi.json is missing - run with NEXUS_OPENAPI_WRITE=true").isNotNull();
        assertThat(actual).as("The API changed but docs/api/openapi.json did not. Regenerate it with "
                + "NEXUS_OPENAPI_WRITE=true (bump nexus.api.version) and review the diff (ADR-051).")
                .isEqualTo(committed);
    }

    /** Deny-by-default mirrored: only PublicEndpoints are documented without the bearer requirement. */
    @Test
    void securityMatchesTheFilter() throws Exception {
        JsonNode spec = generated();
        assertThat(spec.path("security").get(0).has("bearer")).isTrue();
        List<String> wrong = new ArrayList<>();
        spec.path("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            if (!METHODS.contains(op.getKey())) {
                return;
            }
            boolean documentedPublic = op.getValue().has("security") && op.getValue().get("security").isEmpty();
            boolean isPublic = PublicEndpoints.isPublic(op.getKey().toUpperCase(Locale.ROOT), path.getKey());
            if (documentedPublic != isPublic) {
                wrong.add(op.getKey() + " " + path.getKey());
            }
        }));
        assertThat(wrong).isEmpty();
        assertThat(spec.path("paths").has("/auth/login")).isTrue();
        assertThat(spec.path("paths").path("/auth/login").path("post").path("security").isEmpty()).isTrue();
    }

    @Test
    void operationIdsAreUniqueAndStable() throws Exception {
        Set<String> seen = new HashSet<>();
        List<String> duplicates = new ArrayList<>();
        generated().path("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            if (METHODS.contains(op.getKey()) && !seen.add(op.getValue().path("operationId").asString())) {
                duplicates.add(op.getValue().path("operationId").asString());
            }
        }));
        assertThat(duplicates).isEmpty();
        assertThat(seen).allMatch(id -> id.matches("[A-Z][A-Za-z]+_[a-z][A-Za-z]+"));
    }

    @Test
    void theLiveEndpointStillNeedsAToken() throws Exception {
        assertThat(mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    private JsonNode generated() throws Exception {
        MockHttpServletResponse r = mockMvc.perform(get("/v3/api-docs").header(HttpHeaders.AUTHORIZATION, login()))
                .andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
        ObjectNode spec = (ObjectNode) objectMapper.readTree(r.getContentAsString());
        spec.remove("servers");   // http://localhost:<random port> - not part of the contract
        return spec;
    }

    private static String canonical(JsonNode spec) {
        Object tree = PRETTY.convertValue(spec, Object.class);
        return PRETTY.writeValueAsString(sortDeep(tree)) + "\n";
    }

    @SuppressWarnings("unchecked")
    private static Object sortDeep(Object node) {
        if (node instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            ((Map<String, Object>) map).forEach((k, v) -> sorted.put(k, sortDeep(v)));
            return sorted;
        }
        if (node instanceof List<?> list) {
            return list.stream().map(OpenApiContractIntegrationTest::sortDeep).toList();
        }
        return node;
    }

    /**
     * Any change needs a new version. Removing an operation (or a whole path) breaks clients
     * that use it: that needs a MAJOR bump.
     */
    static void assertVersionBumped(JsonNode before, JsonNode after) {
        String oldVersion = before.path("info").path("version").asString();
        String newVersion = after.path("info").path("version").asString();
        assertThat(newVersion).as("the contract changed: bump nexus.api.version (was %s)", oldVersion)
                .isNotEqualTo(oldVersion);
        List<String> removed = new ArrayList<>();
        before.path("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            if (METHODS.contains(op.getKey()) && after.path("paths").path(path.getKey()).path(op.getKey()).isMissingNode()) {
                removed.add(op.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey());
            }
        }));
        if (!removed.isEmpty()) {
            assertThat(major(newVersion)).as("operations removed %s: that breaks clients - bump the MAJOR version",
                    removed).isGreaterThan(major(oldVersion));
        }
    }

    private static int major(String version) {
        return Integer.parseInt(version.split("\\.")[0]);
    }

    private String login() throws Exception {
        String email = "oa-" + UUID.randomUUID() + "@example.com";
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(objectMapper
                .writeValueAsString(Map.of("email", email, "password", "s3cret1234", "displayName", "A"))));
        String body = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(objectMapper
                .writeValueAsString(Map.of("email", email, "password", "s3cret1234")))).andReturn().getResponse()
                .getContentAsString();
        return "Bearer " + objectMapper.readTree(body).get("accessToken").asString();
    }
}
