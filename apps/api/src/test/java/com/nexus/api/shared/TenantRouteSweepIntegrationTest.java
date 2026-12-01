package com.nexus.api.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * ROADMAP 14.3. Attacks EVERY operation of the checked-in contract that takes an id, so a new
 * route cannot skip the tenant tests: an id, or a request body, this test does not know fails it.
 * {@link TenantIsolationIntegrationTest} remains the place for resource-specific cases.
 *
 * <p>The attacker owns a real organization with one of everything. Another tenant's id must get
 * the same answer as an id that does not exist, and nothing may be written:
 * <ol>
 *   <li>every id in the path is the victim's;</li>
 *   <li>the attacker's own scope, with one child id of the victim's (ADR-041: with the victim's
 *       scope in the path the access check fails first and never reaches the child filter);</li>
 *   <li>the victim's id in a body field or a query filter.</li>
 * </ol>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class TenantRouteSweepIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Path CONTRACT = Path.of("..", "..", "docs", "api", "openapi.json");
    private static final Pattern PARAM = Pattern.compile("\\{(\\w+)}");
    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");

    /** Everything a rejected request could have changed, its audit record and events included. */
    private static final List<String> TABLES = List.of("organizations", "organization_members", "projects",
            "project_members", "issues", "issue_comments", "issue_labels", "issue_label_assignments",
            "issue_import_refs", "environments",
            "deployments", "deployment_transitions", "incidents", "incident_timeline", "incident_counters",
            "alert_rules", "automations", "automation_runs", "teams", "team_members", "notifications",
            "audit_events", "outbox_events");

    /** Which table proves that an id of the fixture is real (a made-up id would pass every check). */
    private static final Map<String, String> TABLE_OF = Map.ofEntries(
            Map.entry("organizationId", "organizations"), Map.entry("projectId", "projects"),
            Map.entry("issueId", "issues"), Map.entry("commentId", "issue_comments"),
            Map.entry("labelId", "issue_labels"), Map.entry("environmentId", "environments"),
            Map.entry("deploymentId", "deployments"), Map.entry("incidentId", "incidents"),
            Map.entry("ruleId", "alert_rules"), Map.entry("automationId", "automations"),
            Map.entry("teamId", "teams"), Map.entry("userId", "users"),
            Map.entry("notificationId", "notifications"));

    /** A VALID body per operation: an invalid one would be a 400 and never reach the tenant check. */
    private static final Map<String, Map<String, Object>> BODIES = Map.ofEntries(
            Map.entry("PATCH /issues/{id}", Map.of("title", "x", "expectedVersion", 0)),
            Map.entry("PUT /issues/{id}/assignee", Map.of("expectedVersion", 0)),
            Map.entry("POST /issues/{id}/restore", Map.of("expectedVersion", 0)),
            Map.entry("PATCH /issues/{id}/status", Map.of("status", "IN_PROGRESS", "expectedVersion", 0)),
            Map.entry("POST /issues/{issueId}/comments", Map.of("body", "x")),
            Map.entry("PATCH /issues/{issueId}/comments/{commentId}", Map.of("body", "x", "expectedVersion", 0)),
            Map.entry("POST /organizations/{organizationId}/members", Map.of("email", "a@example.com", "role", "MEMBER")),
            Map.entry("PATCH /organizations/{organizationId}/members/{userId}", Map.of("role", "MEMBER")),
            Map.entry("POST /organizations/{organizationId}/teams", Map.of("name", "x", "slug", "sweep")),
            Map.entry("PATCH /organizations/{organizationId}/teams/{teamId}", Map.of("name", "x", "expectedVersion", 0)),
            Map.entry("POST /projects/{projectId}/alert-rules",
                    Map.of("metric", "m", "comparator", "GT", "threshold", 1, "severity", "SEV1")),
            Map.entry("POST /projects/{projectId}/assistant/questions", Map.of("question", "x")),
            Map.entry("POST /projects/{projectId}/automations",
                    Map.of("name", "x", "trigger", "DEPLOYMENT_FINISHED", "statuses", List.of("FAILED"), "severity", "SEV1")),
            Map.entry("POST /projects/{projectId}/environments", Map.of("name", "sweep", "tier", "STAGING")),
            Map.entry("PATCH /projects/{projectId}/environments/{environmentId}",
                    Map.of("name", "sweep", "expectedVersion", 0)),
            Map.entry("POST /projects/{projectId}/environments/{environmentId}/deployments", Map.of("release", "9.9.9")),
            Map.entry("POST /projects/{projectId}/incidents", Map.of("title", "x")),
            Map.entry("POST /projects/{projectId}/incidents/{incidentId}/notes", Map.of("text", "x")),
            Map.entry("POST /projects/{projectId}/incidents/{incidentId}/status",
                    Map.of("status", "ACKNOWLEDGED", "expectedVersion", 0)),
            Map.entry("POST /projects/{projectId}/labels", Map.of("name", "sweep", "color", "#ff0000")),
            Map.entry("PATCH /projects/{projectId}/labels/{labelId}", Map.of("name", "sweep", "color", "#00ff00")),
            Map.entry("POST /projects/{projectId}/members", Map.of("email", "a@example.com")),
            Map.entry("POST /projects/{projectId}/metric-samples", Map.of("metric", "m", "value", 1)),
            Map.entry("POST /projects/{projectId}/issue-imports",
                    Map.of("source", "CSV", "dryRun", false, "items", List.of(Map.of("externalId", "sweep", "title", "x")))),
            Map.entry("PUT /projects/{projectId}/repository", Map.of("url", "https://github.com/a/b")),
            Map.entry("PATCH /projects/{projectId}/visibility", Map.of("visibility", "ORGANIZATION")),
            Map.entry("POST /projects", Map.of("name", "x", "key", "SWP")),
            Map.entry("POST /issues", Map.of("title", "x")));

    /**
     * Child ids whose answer is not a 404, with the exact status. The comparison still applies: a
     * person who is not a member of my organization looks the same whether or not they exist.
     */
    private static final Map<String, Integer> NOT_404 = Map.of(
            "PUT /organizations/{organizationId}/teams/{teamId}/members/{userId} userId", 400,
            "DELETE /organizations/{organizationId}/teams/{teamId}/members/{userId} userId", 204);   // idempotent

    /**
     * Any 4xx: the status of a bad reference differs per field. Being identical is not enough. An
     * endpoint that ACCEPTS any id answers the same for both (found by mutation testing:
     * metric-samples without its environment check).
     */
    private static final int REFUSED = -1;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    private JsonNode contract;
    private Tenant victim;
    private Tenant attacker;

    @BeforeEach
    void twoTenantsWithOneOfEverything() throws Exception {
        contract = json.readTree(Files.readString(CONTRACT));
        victim = tenant("VIC");
        attacker = tenant("ATK");
    }

    @Test
    void everyIdOfTheFixtureIsARealRow() {
        for (Tenant tenant : List.of(victim, attacker)) {
            assertThat(tenant.ids.keySet()).containsExactlyInAnyOrderElementsOf(withKey(TABLE_OF.keySet()));
            TABLE_OF.forEach((name, table) -> assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM " + table + " WHERE id = ?::uuid", Integer.class, tenant.ids.get(name)))
                    .as(name).isEqualTo(1));
        }
    }

    @Test
    void anotherTenantsIdsInThePathLookNonexistentOnEveryRoute() throws Exception {
        Map<String, Long> before = fingerprint();
        List<String> problems = new ArrayList<>();
        int attacked = 0;
        for (Operation op : operations()) {
            List<String> params = op.params();
            if (params.isEmpty()) {
                continue;
            }
            Map<String, String> theirs = new HashMap<>();
            Map<String, String> nowhere = new HashMap<>();
            for (String param : params) {
                theirs.put(param, victim.id(op, param));
                nowhere.put(param, nonexistent(op, param));
            }
            compare(op, theirs, nowhere, op.body(), op.body(), "", "", 404, problems);
            attacked++;
        }
        assertThat(problems).isEmpty();
        assertThat(attacked).as("operations with an id in the path").isGreaterThanOrEqualTo(74);
        assertThat(fingerprint()).isEqualTo(before);
    }

    @Test
    void anotherTenantsChildIdUnderMyOwnScopeLooksNonexistentOnEveryRoute() throws Exception {
        Map<String, Long> before = fingerprint();
        List<String> problems = new ArrayList<>();
        int attacked = 0;
        for (Operation op : operations()) {
            List<String> params = op.params();
            for (String child : params.subList(Math.min(1, params.size()), params.size())) {
                Map<String, String> theirs = new HashMap<>();
                params.forEach(param -> theirs.put(param, attacker.id(op, param)));
                Map<String, String> nowhere = new HashMap<>(theirs);
                theirs.put(child, victim.id(op, child));
                nowhere.put(child, nonexistent(op, child));
                compare(op, theirs, nowhere, op.body(), op.body(), "", "",
                        NOT_404.getOrDefault(op + " " + child, 404), problems);
                attacked++;
            }
        }
        assertThat(problems).isEmpty();
        assertThat(attacked).as("child ids attacked").isGreaterThanOrEqualTo(30);
        assertThat(fingerprint()).isEqualTo(before);
    }

    @Test
    void anotherTenantsIdInABodyOrAFilterLooksNonexistentOnEveryRoute() throws Exception {
        Map<String, Long> before = fingerprint();
        List<String> problems = new ArrayList<>();
        List<String> attacked = new ArrayList<>();
        for (Operation op : operations()) {
            Map<String, String> mine = new HashMap<>();
            op.params().forEach(param -> mine.put(param, attacker.id(op, param)));
            for (String field : op.uuidBodyFields()) {
                Map<String, Object> theirs = new LinkedHashMap<>(op.body());
                Map<String, Object> nowhere = new LinkedHashMap<>(op.body());
                theirs.put(field, victim.reference(field));
                nowhere.put(field, UUID.randomUUID().toString());
                compare(op, mine, mine, theirs, nowhere, "", "", REFUSED, problems);
                attacked.add(op + " body " + field);
            }
            for (String filter : op.uuidFilters()) {
                compare(op, mine, mine, null, null, "?" + filter + "=" + victim.reference(filter),
                        "?" + filter + "=" + UUID.randomUUID(), 200, problems);
                attacked.add(op + " filter " + filter);
            }
        }
        assertThat(problems).isEmpty();
        assertThat(attacked).as("UUID inputs outside the path").hasSizeGreaterThanOrEqualTo(10);
        assertThat(fingerprint()).isEqualTo(before);

        // Control: the same request with the attacker's OWN id works. Otherwise two identical
        // validation errors would pass for isolation.
        for (Operation op : operations()) {
            Map<String, String> mine = new HashMap<>();
            op.params().forEach(param -> mine.put(param, attacker.id(op, param)));
            for (String field : op.uuidBodyFields()) {
                Map<String, Object> own = new LinkedHashMap<>(op.body());
                own.put(field, attacker.reference(field));
                MockHttpServletResponse response = send(op, mine, own, "");
                assertThat(response.getStatus()).as("control %s %s: %s", op, field, response.getContentAsString())
                        .isBetween(200, 204);
            }
        }
    }

    // --- the comparison

    private void compare(Operation op, Map<String, String> theirs, Map<String, String> nowhere,
                         Map<String, Object> theirBody, Map<String, Object> nowhereBody, String theirQuery,
                         String nowhereQuery, int expected, List<String> problems) throws Exception {
        MockHttpServletResponse a = send(op, theirs, theirBody, theirQuery);
        MockHttpServletResponse b = send(op, nowhere, nowhereBody, nowhereQuery);
        String seen = a.getStatus() + " " + a.getContentAsString() + " / " + b.getStatus() + " " + b.getContentAsString();
        boolean asExpected = expected == REFUSED ? a.getStatus() >= 400 && a.getStatus() < 500
                : a.getStatus() == expected;
        if (!asExpected) {
            problems.add(op + " " + theirs + ": expected " + (expected == REFUSED ? "a 4xx" : expected) + ": " + seen);
        } else if (a.getStatus() != b.getStatus() || !headers(a).equals(headers(b)) || !body(a).equals(body(b))) {
            problems.add(op + " " + theirs + ": distinguishable: " + seen);
        }
    }

    private MockHttpServletResponse send(Operation op, Map<String, String> ids, Map<String, Object> body, String query)
            throws Exception {
        String path = PARAM.matcher(op.path).replaceAll(m -> ids.get(m.group(1)));
        String required = op.needsExpectedVersion() ? "?expectedVersion=0" : query;
        MockHttpServletRequestBuilder r = request(HttpMethod.valueOf(op.method), path + required);
        if (body != null) {
            r = withBody(r, body);
        }
        return mockMvc.perform(r.header(HttpHeaders.AUTHORIZATION, attacker.bearer)).andReturn().getResponse();
    }

    private static Map<String, List<String>> headers(MockHttpServletResponse response) {
        Map<String, List<String>> headers = new TreeMap<>();
        response.getHeaderNames().forEach(name -> headers.put(name, response.getHeaders(name)));
        return headers;
    }

    private String body(MockHttpServletResponse response) throws Exception {
        String content = response.getContentAsString();
        if (content.isEmpty()) {
            return content;
        }
        JsonNode node = json.readTree(content);
        if (node instanceof ObjectNode object) {
            object.remove("timestamp");
        }
        return json.writeValueAsString(node);
    }

    /** Order-independent content hash of every table, so an UPDATE is caught, not only an INSERT. */
    private Map<String, Long> fingerprint() {
        Map<String, Long> result = new TreeMap<>();
        for (String table : TABLES) {
            result.put(table, jdbc.queryForObject("SELECT count(*) + COALESCE(sum(hashtextextended(t::text, 0) % 1000000007), 0)"
                    + " FROM " + table + " t", Long.class));
        }
        return result;
    }

    // --- the contract

    private List<Operation> operations() {
        List<Operation> operations = new ArrayList<>();
        contract.get("paths").properties().forEach(path -> path.getValue().properties().forEach(entry -> {
            if (METHODS.contains(entry.getKey())) {
                operations.add(new Operation(entry.getKey().toUpperCase(java.util.Locale.ROOT), path.getKey(),
                        entry.getValue()));
            }
        }));
        return operations;
    }

    private static String nonexistent(Operation op, String param) {
        return param.equals("key") ? "NOPE-1" : UUID.randomUUID().toString();
    }

    private static Set<String> withKey(Set<String> names) {
        Set<String> all = new java.util.HashSet<>(names);
        all.add("key");
        return all;
    }

    private final class Operation {
        private final String method;
        private final String path;
        private final JsonNode spec;

        private Operation(String method, String path, JsonNode spec) {
            this.method = method;
            this.path = path;
            this.spec = spec;
        }

        private List<String> params() {
            List<String> params = new ArrayList<>();
            Matcher m = PARAM.matcher(path);
            while (m.find()) {
                params.add(m.group(1));
            }
            return params;
        }

        private Map<String, Object> body() {
            if (!spec.has("requestBody")) {
                return null;
            }
            assertThat(BODIES).as("a new operation takes a body: add a valid one to BODIES").containsKey(toString());
            return BODIES.get(toString());
        }

        private List<String> uuidBodyFields() {
            List<String> fields = new ArrayList<>();
            if (spec.has("requestBody")) {
                JsonNode schema = spec.get("requestBody").get("content").properties().iterator().next().getValue()
                        .get("schema");
                if (schema.has("$ref")) {
                    String name = schema.get("$ref").asString();
                    schema = contract.get("components").get("schemas").get(name.substring(name.lastIndexOf('/') + 1));
                }
                if (schema.has("properties")) {
                    schema.get("properties").properties().forEach(p -> {
                        if (isUuid(p.getValue())) {
                            fields.add(p.getKey());
                        }
                    });
                }
            }
            return fields;
        }

        private List<String> uuidFilters() {
            List<String> filters = new ArrayList<>();
            if (spec.has("parameters")) {
                spec.get("parameters").forEach(p -> {
                    if (p.get("in").asString().equals("query") && isUuid(p.get("schema"))) {
                        filters.add(p.get("name").asString());
                    }
                });
            }
            return filters;
        }

        private boolean needsExpectedVersion() {
            if (spec.has("parameters")) {
                for (JsonNode p : spec.get("parameters")) {
                    if (p.get("in").asString().equals("query") && p.get("name").asString().equals("expectedVersion")) {
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static boolean isUuid(JsonNode schema) {
        return schema.has("format") && schema.get("format").asString().equals("uuid");
    }

    // --- the fixture

    private final class Tenant {
        private final Map<String, String> ids = new HashMap<>();
        private String bearer;

        /** The id for a path parameter. {@code {id}} is named after the resource in front of it. */
        private String id(Operation op, String param) {
            String name = param;
            if (param.equals("id")) {
                name = op.path.startsWith("/me/notifications/") ? "notificationId"
                        : op.path.startsWith("/organizations/") ? "organizationId"
                        : op.path.startsWith("/projects/") ? "projectId"
                        : op.path.startsWith("/issues/") ? "issueId" : "unknown";
            }
            assertThat(ids).as("%s has an id this sweep does not know: add it to the fixture", op).containsKey(name);
            return ids.get(name);
        }

        /** The id for a body field or a query filter. */
        private String reference(String field) {
            String name = switch (field) {
                case "assigneeId", "actorId" -> "userId";
                case "resourceId" -> "issueId";
                default -> field;
            };
            assertThat(ids).as("a new UUID input '%s': add it to the fixture", field).containsKey(name);
            return ids.get(name);
        }
    }

    private Tenant tenant(String key) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = key.toLowerCase(java.util.Locale.ROOT) + "-" + suffix + "@example.com";
        Tenant t = new Tenant();
        mockMvc.perform(withBody(post("/auth/register"),
                Map.of("email", email, "password", "s3cret1234", "displayName", key)));
        t.bearer = "Bearer " + json.readTree(mockMvc.perform(withBody(post("/auth/login"),
                        Map.of("email", email, "password", "s3cret1234"))).andReturn().getResponse().getContentAsString())
                .get("accessToken").asString();
        t.ids.put("userId", jdbc.queryForObject("SELECT id::text FROM users WHERE email = ?", String.class, email));
        String org = create(t, "organizationId", "/organizations",
                Map.of("name", key, "slug", key.toLowerCase(java.util.Locale.ROOT) + "-" + suffix));
        String project = create(t, "projectId", "/projects", Map.of("organizationId", org, "name", key, "key", key));
        String issue = create(t, "issueId", "/issues", Map.of("projectId", project, "title", key));
        t.ids.put("key", key + "-1");
        create(t, "commentId", "/issues/" + issue + "/comments", Map.of("body", "hello"));
        String label = create(t, "labelId", "/projects/" + project + "/labels", Map.of("name", "bug", "color", "#ff0000"));
        assertThat(mockMvc.perform(post("/issues/" + issue + "/labels/" + label)
                .header(HttpHeaders.AUTHORIZATION, t.bearer)).andReturn().getResponse().getStatus()).isLessThan(300);
        String environment = create(t, "environmentId", "/projects/" + project + "/environments",
                Map.of("name", "staging", "tier", "STAGING"));
        create(t, "deploymentId", "/projects/" + project + "/environments/" + environment + "/deployments",
                Map.of("release", "1.0.0"));
        create(t, "incidentId", "/projects/" + project + "/incidents", Map.of("title", "outage"));
        create(t, "ruleId", "/projects/" + project + "/alert-rules",
                Map.of("metric", "errors", "comparator", "GT", "threshold", 5, "severity", "SEV1"));
        create(t, "automationId", "/projects/" + project + "/automations",
                Map.of("name", "runbook", "trigger", "INCIDENT_OPENED", "note", "read it"));
        String team = create(t, "teamId", "/organizations/" + org + "/teams", Map.of("name", "core", "slug", "core"));
        assertThat(mockMvc.perform(put("/organizations/" + org + "/teams/" + team + "/members/" + t.ids.get("userId"))
                .header(HttpHeaders.AUTHORIZATION, t.bearer)).andReturn().getResponse().getStatus()).isLessThan(300);
        String notification = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO notifications (id, recipient_id, tenant_id, type, issue_id, project_id, event_id) "
                        + "VALUES (?::uuid, ?::uuid, ?::uuid, 'ISSUE_CREATED', ?::uuid, ?::uuid, ?::uuid)",
                notification, t.ids.get("userId"), org, issue, project, UUID.randomUUID().toString());
        t.ids.put("notificationId", notification);
        assertThat(mockMvc.perform(get("/issues/" + issue).header(HttpHeaders.AUTHORIZATION, t.bearer))
                .andReturn().getResponse().getStatus()).as("control: the owner can use it").isEqualTo(200);
        return t;
    }

    private String create(Tenant t, String name, String path, Map<String, Object> body) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(withBody(post(path), body)
                .header(HttpHeaders.AUTHORIZATION, t.bearer)).andReturn().getResponse();
        assertThat(response.getStatus()).as("setup %s: %s", path, response.getContentAsString()).isBetween(200, 202);
        String id = json.readTree(response.getContentAsString()).get("id").asString();
        t.ids.put(name, id);
        return id;
    }

    private MockHttpServletRequestBuilder withBody(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }
}
