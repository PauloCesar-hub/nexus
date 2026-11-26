package com.nexus.api.ai.application.service;

import com.nexus.api.ai.domain.model.AssistantTool;
import com.nexus.api.ai.domain.model.InvalidToolArgumentsException;
import com.nexus.api.ai.domain.model.ToolArguments;
import com.nexus.api.audit.application.query.ListAuditEventsQuery;
import com.nexus.api.deployment.application.query.DeploymentDigest;
import com.nexus.api.incident.application.query.IncidentDigest;
import com.nexus.api.issue.application.query.IssueSummaryQuery;
import com.nexus.api.project.application.query.ProjectSummaryQuery;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs ONE tool call for the end user (ADR-050). Every tool is a thin wrapper over another
 * context's read model, called with the CALLER's id and the server-fixed scope - so it can
 * never see more than that person could through the REST API. Access refusals come back
 * as {@code empty()} (boolean checks), so nothing thrown by a transactional bean is caught.
 */
@Service
public class AssistantToolExecutor {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ISSUE_KEY = Pattern.compile("^(?:([A-Z][A-Z0-9]{1,9})-)?#?(\\d{1,9})$");

    private final ProjectSummaryQuery projects;
    private final IssueSummaryQuery issues;
    private final IncidentDigest incidents;
    private final DeploymentDigest deployments;
    private final ListAuditEventsQuery audit;
    private final IssueRetrieval retrieval;
    private final int maxResultChars;

    public AssistantToolExecutor(ProjectSummaryQuery projects, IssueSummaryQuery issues, IncidentDigest incidents,
                                 DeploymentDigest deployments, ListAuditEventsQuery audit, IssueRetrieval retrieval,
                                 @Value("${nexus.ai.assistant.max-tool-result-chars:16000}") int maxResultChars) {
        this.projects = projects;
        this.issues = issues;
        this.incidents = incidents;
        this.deployments = deployments;
        this.audit = audit;
        this.retrieval = retrieval;
        this.maxResultChars = maxResultChars;
    }

    /** The tools offered to the model: retrieval only when it is enabled (ADR-054). */
    public List<AssistantTool> available() {
        return AssistantTool.all().stream()
                .filter(t -> t != AssistantTool.FIND_RELATED_ISSUES || retrieval.enabled())
                .toList();
    }

    public ToolOutcome execute(AssistantScope scope, AssistantTool tool, Map<String, Object> rawArguments) {
        if (!available().contains(tool)) {
            return error("unknown_tool", "use only the provided tools");   // not offered = does not exist
        }
        Optional<?> result;
        try {
            result = run(scope, tool, new ToolArguments(tool, rawArguments));
        } catch (InvalidToolArgumentsException invalid) {
            return error("invalid_arguments", invalid.getMessage());
        } catch (AiUnavailableException unavailable) {
            // Thrown by the embedding call (not a transactional bean): the question goes on without it.
            return error("unavailable", "semantic search is unavailable right now; use search_issues");
        }
        if (result.isEmpty()) {
            return tool == AssistantTool.GET_AUDIT_EVENTS
                    ? error("forbidden", "the user may not read the audit trail")
                    : error("not_found", "nothing found");
        }
        String json = JSON.writeValueAsString(Map.of("result", result.get()));
        if (json.length() > maxResultChars) {
            return error("result_too_large", "ask for fewer items");
        }
        return new ToolOutcome("ok", json);
    }

    private Optional<?> run(AssistantScope scope, AssistantTool tool, ToolArguments args) {
        return switch (tool) {
            case GET_PROJECT -> projects.forMember(scope.projectId(), scope.callerId());
            case GET_ISSUE -> issueNumber(scope, args.stringOrNull("key", 30))
                    .flatMap(n -> issues.byNumber(scope.projectId(), scope.callerId(), n));
            case SEARCH_ISSUES -> issues.search(scope.projectId(), scope.callerId(),
                    args.namesFrom("statuses", IssueSummaryQuery.STATUSES, 10),
                    args.namesFrom("priorities", IssueSummaryQuery.PRIORITIES, 10),
                    args.stringOrNull("text", IssueSummaryQuery.MAX_TEXT),
                    args.intOr("limit", 1, IssueSummaryQuery.MAX_LIMIT, 10));
            case FIND_RELATED_ISSUES -> retrieval.related(scope, requiredText(args),
                    args.intOr("limit", 1, IssueRetrieval.MAX_LIMIT, 5));
            case GET_INCIDENTS -> incidents.incidents(scope.projectId(), scope.callerId(),
                    args.booleanOr("unresolvedOnly", false), args.intOr("limit", 1, IncidentDigest.MAX_LIMIT, 10));
            case GET_DEPLOYMENTS -> deployments.recent(scope.projectId(), scope.callerId(),
                    args.stringOrNull("environment", 100),
                    args.intOr("limit", 1, DeploymentDigest.MAX_PER_ENVIRONMENT, 5));
            case GET_METRICS -> incidents.metrics(scope.projectId(), scope.callerId(), metricName(args),
                    window(args));
            case GET_AUDIT_EVENTS -> audit.recentFor(scope.organizationId(), scope.callerId(),
                    args.intOr("limit", 1, 20, 10));
        };
    }

    /**
     * "NEX-12", "nex-12", "12" or "#12" -> 12, but only for THIS project's key: another
     * project's key is "not found" here, without saying whether it exists.
     */
    private static Optional<Integer> issueNumber(AssistantScope scope, String raw) {
        if (raw == null) {
            throw new InvalidToolArgumentsException("key is required");
        }
        Matcher m = ISSUE_KEY.matcher(raw.toUpperCase(Locale.ROOT));
        if (!m.matches()) {
            throw new InvalidToolArgumentsException("key must look like " + scope.projectKey() + "-12");
        }
        if (m.group(1) != null && !m.group(1).equals(scope.projectKey())) {
            return Optional.empty();
        }
        return Optional.of(Integer.parseInt(m.group(2)));
    }

    private static String requiredText(ToolArguments args) {
        String text = args.stringOrNull("text", IssueRetrieval.MAX_TEXT);
        if (text == null) {
            throw new InvalidToolArgumentsException("text is required");
        }
        return text;
    }

    private static String metricName(ToolArguments args) {
        String metric = args.stringOrNull("metric", 64);
        if (metric != null && !IncidentDigest.isValidMetric(metric)) {
            throw new InvalidToolArgumentsException("metric must be lower-case letters, digits, '_' and '.'");
        }
        return metric;
    }

    private static String window(ToolArguments args) {
        String window = args.stringOrNull("window", 4);
        if (window == null) {
            return "1h";
        }
        if (!IncidentDigest.WINDOWS.containsKey(window)) {
            throw new InvalidToolArgumentsException("window must be 15m, 1h, 6h or 24h");
        }
        return window;
    }

    private static ToolOutcome error(String outcome, String message) {
        return new ToolOutcome(outcome, JSON.writeValueAsString(Map.of("error", outcome, "message", message)));
    }
}
