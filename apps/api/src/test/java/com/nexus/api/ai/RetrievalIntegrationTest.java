package com.nexus.api.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.ai.application.service.ChatMessage;
import com.nexus.api.ai.application.service.ChatModel;
import com.nexus.api.ai.application.service.ChatRequest;
import com.nexus.api.ai.application.service.ChatResult;
import com.nexus.api.ai.application.service.EmbeddingModel;
import com.nexus.api.ai.application.service.IssueIndexer;
import com.nexus.api.ai.application.service.ToolCall;
import com.nexus.api.ai.domain.model.IndexClaim;
import com.nexus.api.ai.domain.model.IndexHit;
import com.nexus.api.ai.domain.repository.IssueEmbeddingIndex;
import com.nexus.api.issue.application.query.IssueSummaryQuery;
import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 10.3 / ADR-054 against real Postgres + pgvector. The embedding model is a
 * deterministic bag of hashed words (shared words = close vectors), so what is verified is
 * the pipeline and the tenant boundary, not a model's notion of meaning.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class RetrievalIntegrationTest extends AbstractPostgresIntegrationTest {

    /** Bag of words hashed into 64 dimensions, L2-normalised. Deterministic; empty text = zero vector. */
    static final class HashingEmbeddings implements EmbeddingModel {
        final AtomicInteger calls = new AtomicInteger();
        volatile String model = "hash-64";
        volatile boolean failing;

        @Override
        public float[] embed(String text, Purpose purpose) {
            calls.incrementAndGet();
            if (failing) {
                throw new com.nexus.api.ai.application.service.AiUnavailableException("connection", null);
            }
            float[] v = new float[64];
            for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
                if (!word.isEmpty()) {
                    v[Math.floorMod(word.hashCode(), 64)] += 1;
                }
            }
            double norm = 0;
            for (float f : v) {
                norm += f * f;
            }
            if (norm > 0) {
                for (int i = 0; i < v.length; i++) {
                    v[i] = (float) (v[i] / Math.sqrt(norm));
                }
            }
            return v;
        }

        @Override
        public String model() {
            return model;
        }

        @Override
        public boolean enabled() {
            return true;
        }
    }

    static final class ScriptedModel implements ChatModel {
        final Deque<Function<ChatRequest, ChatResult>> script = new ArrayDeque<>();
        final List<ChatRequest> requests = new ArrayList<>();

        @Override
        public synchronized ChatResult chat(ChatRequest request) {
            requests.add(request);
            return script.isEmpty() ? text("fallback") : script.poll().apply(request);
        }

        @Override
        public String provider() {
            return "scripted";
        }
    }

    @TestConfiguration
    static class Models {
        @Bean
        @Primary
        HashingEmbeddings hashingEmbeddings() {
            return new HashingEmbeddings();
        }

        @Bean
        @Primary
        ScriptedModel retrievalScriptedModel() {
            return new ScriptedModel();
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private HashingEmbeddings embeddings;
    @Autowired
    private ScriptedModel model;
    @Autowired
    private OutboxRelay relay;
    @Autowired
    private IssueIndexer indexer;
    @Autowired
    private IssueEmbeddingIndex index;
    @Autowired
    private IssueSummaryQuery issueSummaries;

    private String owner;
    private String org;
    private String project;
    private String login;
    private String checkout;
    private String rival;
    private String rivalOrg;
    private String rivalProject;
    private String rivalIssue;

    @BeforeEach
    void setUp() throws Exception {
        embeddings.model = "hash-64";
        embeddings.failing = false;
        model.script.clear();
        model.requests.clear();
        owner = login("r-" + UUID.randomUUID() + "@example.com");
        org = newOrganization(owner);
        project = newProject(org, "RAG", owner);
        login = issue(project, "Login page times out", "Users wait at the login form after the update", owner);
        checkout = issue(project, "Checkout payment fails", "Card provider declines", owner);
        issue(project, "Dark mode colors", "Settings screen palette", owner);
        // Another tenant with the SAME words: the most similar vectors in the whole table.
        rival = login("x-" + UUID.randomUUID() + "@example.com");
        rivalOrg = newOrganization(rival);
        rivalProject = newProject(rivalOrg, "RIV", rival);
        rivalIssue = issue(rivalProject, "Login page times out", "Users wait at the login form after the update",
                rival);
        relay.drainAll();
        indexer.indexAll();
    }

    // --- the pipeline

    @Test
    void createdIssuesAreQueuedByTheOutboxAndEmbeddedOutsideItWithTheirTenant() {
        Map<String, Object> row = jdbc.queryForMap("SELECT organization_id, project_id, model, pending_since, "
                + "lease_until, vector_dims(embedding) AS dims FROM issue_embeddings WHERE issue_id = ?::uuid", login);

        assertThat(row.get("organization_id").toString()).isEqualTo(org);
        assertThat(row.get("project_id").toString()).isEqualTo(project);
        assertThat(row.get("model")).isEqualTo("hash-64");
        assertThat(row.get("dims")).isEqualTo(64);
        assertThat(row.get("pending_since")).isNull();
        assertThat(row.get("lease_until")).isNull();
    }

    @Test
    void importedIssuesAreQueuedToo() throws Exception {   // ADR-074: they publish IssueImported, not IssueCreated
        ok(call(post("/projects/" + project + "/issue-imports"), Map.of("source", "CSV", "dryRun", false, "items",
                List.of(Map.of("externalId", "1", "title", "Imported"))), owner));
        relay.drainAll();
        assertThat(pending(jdbc.queryForObject("SELECT issue_id::text FROM issue_import_refs WHERE project_id = ?::uuid",
                String.class, project))).isTrue();
    }

    @Test
    void theAssistantFindsIssuesByMeaningNearestFirstWithinItsProjectOnly() throws Exception {
        model.script.add(r -> tools(new ToolCall("find_related_issues", Map.of("text", "the login form times out"))));
        model.script.add(r -> text(lastTool(r)));

        JsonNode answer = ask(project, "Is there anything about logins hanging?", owner);
        JsonNode result = objectMapper.readTree(answer.get("answer").asString()).get("result");

        assertThat(result.get(0).get("issue").get("key").asString()).isEqualTo("RAG-1");
        assertThat(result.get(0).get("similarity").asDouble()).isGreaterThan(result.get(1).get("similarity")
                .asDouble());
        assertThat(answer.get("answer").asString()).doesNotContain("RIV-").doesNotContain(rivalIssue);
        assertThat(answer.get("toolCalls").get(0).get("outcome").asString()).isEqualTo("ok");
        // The tool was offered with a text argument and no scope argument.
        assertThat(model.requests.getFirst().tools()).anySatisfy(t -> assertThat(t.name())
                .isEqualTo("find_related_issues"));
    }

    @Test
    void anEditRequeuesTheIssueAndTheNewTextIsWhatIsFound() throws Exception {
        call(patch("/issues/" + checkout), Map.of("title", "Login button invisible", "expectedVersion",
                version(checkout)), owner);
        relay.drainAll();
        assertThat(pending(checkout)).isTrue();
        indexer.indexAll();
        assertThat(pending(checkout)).isFalse();

        model.script.add(r -> tools(new ToolCall("find_related_issues", Map.of("text", "login button invisible",
                "limit", 1))));
        model.script.add(r -> text(lastTool(r)));
        assertThat(ask(project, "q", owner).get("answer").asString()).contains("RAG-2").doesNotContain("RAG-1");
    }

    @Test
    void aChangeDuringTheModelCallIsNotOverwrittenByTheOldVector() {
        jdbc.update("UPDATE issue_embeddings SET pending_since = now() WHERE issue_id = ?::uuid", login);
        IndexClaim claim = index.claim(10, Duration.ofMinutes(10)).stream()
                .filter(c -> c.issueId().toString().equals(login)).findFirst().orElseThrow();
        // Another claim cannot take it while the lease runs.
        assertThat(index.claim(10, Duration.ofMinutes(10))).noneMatch(c -> c.issueId().toString().equals(login));

        // The text changes while "the model" is working on the old one.
        index.markPending(new com.nexus.api.ai.domain.model.IndexTarget(UUID.fromString(login),
                UUID.fromString(org), UUID.fromString(project)));

        assertThat(index.store(claim.issueId(), claim.revision(), "hash-64", new float[] {1, 0})).isFalse();
        assertThat(pending(login)).isTrue();
        assertThat(jdbc.queryForObject("SELECT vector_dims(embedding) FROM issue_embeddings WHERE issue_id = ?::uuid",
                Integer.class, login)).isEqualTo(64);   // the previous good vector, not the stale one
    }

    @Test
    void aFailedModelCallBacksOffAndIsRetriedLater() {
        jdbc.update("UPDATE issue_embeddings SET pending_since = now() WHERE issue_id = ?::uuid", login);
        embeddings.failing = true;

        indexer.indexAll();

        Map<String, Object> row = jdbc.queryForMap("SELECT attempts, lease_until > now() + interval '20 seconds' "
                + "AS backing_off FROM issue_embeddings WHERE issue_id = ?::uuid", login);
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("backing_off")).isEqualTo(true);
        assertThat(pending(login)).isTrue();

        embeddings.failing = false;
        jdbc.update("UPDATE issue_embeddings SET lease_until = now() - interval '1 second' WHERE issue_id = ?::uuid",
                login);
        indexer.indexAll();
        assertThat(pending(login)).isFalse();
    }

    // --- visibility is re-checked at retrieval (ADR-049 rule 5)

    @Test
    void aTrashedIssueIsNeverReturnedEvenWhileItsVectorIsStillThere() throws Exception {
        ok(call(delete("/issues/" + login).param("expectedVersion", String.valueOf(version(login))), null, owner));
        // Relay NOT drained: the vector is still in the index.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_embeddings WHERE issue_id = ?::uuid", Long.class,
                login)).isEqualTo(1);

        model.script.add(r -> tools(new ToolCall("find_related_issues", Map.of("text", "login page times out"))));
        model.script.add(r -> text(lastTool(r)));
        assertThat(ask(project, "q", owner).get("answer").asString()).doesNotContain("RAG-1")
                .doesNotContain("Login page");

        relay.drainAll();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_embeddings WHERE issue_id = ?::uuid", Long.class,
                login)).isZero();

        ok(call(post("/issues/" + login + "/restore"), Map.of("expectedVersion", version(login)), owner));
        relay.drainAll();
        indexer.indexAll();
        model.script.add(r -> tools(new ToolCall("find_related_issues", Map.of("text", "login page times out"))));
        model.script.add(r -> text(lastTool(r)));
        assertThat(ask(project, "q", owner).get("answer").asString()).contains("RAG-1");
    }

    // --- the tenant boundary, in BOTH layers

    @Test
    void theIndexComparesOnlyTheScopesTenantEvenForAnIdenticalVector() {
        float[] rivalsOwnText = embeddings.embed("Login page times out\n\nUsers wait at the login form after the "
                + "update", EmbeddingModel.Purpose.QUERY);

        List<IndexHit> mine = index.nearest(UUID.fromString(org), UUID.fromString(project), "hash-64", rivalsOwnText,
                20);
        List<IndexHit> crossed = index.nearest(UUID.fromString(org), UUID.fromString(rivalProject), "hash-64",
                rivalsOwnText, 20);

        assertThat(mine).extracting(h -> h.issueId().toString()).doesNotContain(rivalIssue).contains(login);
        assertThat(mine.getFirst().distance()).isLessThan(0.0001);
        // The rival's project under MY organization: the organization filter alone already empties it.
        assertThat(crossed).isEmpty();
    }

    @Test
    void theReCheckDropsAnotherTenantsIssueEvenIfTheIndexReturnedIt() {
        UUID me = jdbc.queryForObject("SELECT creator_id FROM issues WHERE id = ?::uuid", UUID.class, login);

        Map<UUID, ?> seen = issueSummaries.byIds(UUID.fromString(project), me,
                List.of(UUID.fromString(rivalIssue), UUID.fromString(login))).orElseThrow();
        assertThat(seen.keySet()).containsExactly(UUID.fromString(login));

        // And the rival's project itself is invisible to me: empty, not an error.
        assertThat(issueSummaries.byIds(UUID.fromString(rivalProject), me, List.of(UUID.fromString(rivalIssue))))
                .isEmpty();
    }

    @Test
    void anOutsiderCannotUseRetrievalOnAProjectTheyCannotSee() throws Exception {
        int before = embeddings.calls.get();
        model.script.add(r -> tools(new ToolCall("find_related_issues", Map.of("text", "login"))));

        MockHttpServletResponse r = call(post("/projects/" + project + "/assistant/questions"),
                Map.of("question", "q"), rival);

        assertThat(r.getStatus()).isEqualTo(404);
        assertThat(embeddings.calls.get()).isEqualTo(before);   // refused before any model work
    }

    // --- catch-up

    @Test
    void theBackfillRebuildsALostIndexAndAModelChangeReindexesEverything() {
        jdbc.update("DELETE FROM issue_embeddings WHERE project_id = ?::uuid", project);   // derived data
        indexer.restartCatchUp();
        indexer.sweepAll();
        assertThat(pending(login)).isTrue();
        indexer.indexAll();
        assertThat(pending(login)).isFalse();

        embeddings.model = "hash-64-v2";
        // Until re-indexed, vectors of the old model are never compared with the new one's.
        assertThat(index.nearest(UUID.fromString(org), UUID.fromString(project), "hash-64-v2",
                embeddings.embed("login", EmbeddingModel.Purpose.QUERY), 10)).isEmpty();
        indexer.restartCatchUp();
        indexer.sweepAll();
        indexer.indexAll();
        assertThat(jdbc.queryForObject("SELECT model FROM issue_embeddings WHERE issue_id = ?::uuid", String.class,
                login)).isEqualTo("hash-64-v2");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_embeddings WHERE model <> 'hash-64-v2'",
                Long.class)).isZero();
    }

    /** ADR-054: exact search must read ONE project's rows through the project index, never every tenant's. */
    @Test
    void nearestReadsOnlyTheProjectThroughItsIndex() {
        // Realistic shape: thousands of vectors in other projects (on a toy table any plan is fine).
        jdbc.update("INSERT INTO issues (project_id, number, title, creator_id, created_at, updated_at) "
                + "SELECT p.project_id, 1000 + g, 'filler ' || g, p.creator_id, now(), now() "
                + "FROM generate_series(1, 5000) g, (SELECT project_id, creator_id FROM issues "
                + "WHERE project_id = ?::uuid LIMIT 1) p", rivalProject);
        jdbc.update("INSERT INTO issue_embeddings (issue_id, organization_id, project_id, embedding, model, "
                + "indexed_at) SELECT i.id, ?::uuid, i.project_id, (SELECT embedding FROM issue_embeddings "
                + "WHERE issue_id = ?::uuid), 'hash-64', now() FROM issues i WHERE i.project_id = ?::uuid "
                + "AND i.number > 1000", rivalOrg, rivalIssue, rivalProject);
        jdbc.execute("ANALYZE issue_embeddings");

        String plan = jdbc.execute((ConnectionCallback<String>) c -> {
            StringBuilder out = new StringBuilder();
            try (var explain = c.prepareStatement("EXPLAIN SELECT issue_id, embedding <=> ?::vector AS distance "
                    + "FROM issue_embeddings WHERE organization_id = ? AND project_id = ? AND model = ? "
                    + "AND embedding IS NOT NULL AND vector_dims(embedding) = ? ORDER BY distance, issue_id LIMIT ?")) {
                float[] q = embeddings.embed("login", EmbeddingModel.Purpose.QUERY);
                StringBuilder literal = new StringBuilder("[");
                for (int i = 0; i < q.length; i++) {
                    literal.append(i == 0 ? "" : ",").append(q[i]);
                }
                explain.setString(1, literal.append("]").toString());
                explain.setObject(2, UUID.fromString(org));
                explain.setObject(3, UUID.fromString(project));
                explain.setString(4, "hash-64");
                explain.setInt(5, 64);
                explain.setInt(6, 20);
                try (ResultSet rs = explain.executeQuery()) {
                    while (rs.next()) {
                        out.append(rs.getString(1)).append('\n');
                    }
                }
            }
            return out.toString();
        });

        assertThat(plan).as(plan).contains("ix_issue_embeddings_project").doesNotContain("Seq Scan");
    }

    // --- helpers

    private boolean pending(String issueId) {
        return jdbc.queryForObject("SELECT pending_since IS NOT NULL FROM issue_embeddings WHERE issue_id = ?::uuid",
                Boolean.class, issueId);
    }

    private long version(String issueId) {
        return jdbc.queryForObject("SELECT version FROM issues WHERE id = ?::uuid", Long.class, issueId);
    }

    private static ChatResult text(String content) {
        return new ChatResult(new ChatMessage(ChatMessage.Role.ASSISTANT, content, List.of(), null), "scripted-model",
                new ChatResult.Usage(1, 1), Duration.ZERO);
    }

    private static ChatResult tools(ToolCall... calls) {
        return new ChatResult(new ChatMessage(ChatMessage.Role.ASSISTANT, "", List.of(calls), null), "scripted-model",
                new ChatResult.Usage(1, 1), Duration.ZERO);
    }

    private static String lastTool(ChatRequest r) {
        return r.messages().stream().filter(m -> m.role() == ChatMessage.Role.TOOL).map(ChatMessage::content)
                .reduce((a, b) -> b).orElseThrow();
    }

    private JsonNode ask(String projectId, String question, String bearer) throws Exception {
        MockHttpServletResponse r = call(post("/projects/" + projectId + "/assistant/questions"),
                Map.of("question", question), bearer);
        ok(r);
        return objectMapper.readTree(r.getContentAsString());
    }

    private String newOrganization(String bearer) throws Exception {
        return id(call(post("/organizations"), Map.of("name", "R", "slug", "rg-" + UUID.randomUUID().toString()
                .substring(0, 8)), bearer));
    }

    private String newProject(String organization, String key, String bearer) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", organization, "name", key, "key", key,
                "visibility", "ORGANIZATION"), bearer));
    }

    private String issue(String projectId, String title, String description, String bearer) throws Exception {
        return id(call(post("/issues"), Map.of("projectId", projectId, "title", title, "description", description),
                bearer));
    }

    private String login(String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "A"), null);
        return "Bearer " + objectMapper.readTree(call(post("/auth/login"), Map.of("email", email, "password",
                "s3cret1234"), null).getContentAsString()).get("accessToken").asString();
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, Object body, String bearer)
            throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private static void ok(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
    }

    private String id(MockHttpServletResponse r) throws Exception {
        ok(r);
        return objectMapper.readTree(r.getContentAsString()).get("id").asString();
    }
}
