package com.nexus.api.incident.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nexus.api.incident.domain.model.IncidentSeverity;
import com.nexus.api.incident.domain.repository.IncidentRepository;
import com.nexus.api.incident.interfaces.rest.AlertmanagerWebhook;
import com.nexus.api.incident.interfaces.rest.AlertmanagerWebhookController;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AlertIngestionServiceTest {

    private final ProjectAccessService projects = mock(ProjectAccessService.class);

    private AlertIngestionService service(String org, String project) {
        return new AlertIngestionService(projects, mock(IncidentRepository.class), mock(IncidentService.class), org,
                project);
    }

    @Test
    void withoutAnOperationsProjectItIsNotConfigured() {
        assertThatThrownBy(() -> service("", "").ingest(List.of())).isInstanceOf(AlertingNotConfiguredException.class);
        UUID org = UUID.randomUUID();
        UUID project = UUID.randomUUID();
        when(projects.isInOrganization(project, org)).thenReturn(false);
        assertThatThrownBy(() -> service(org.toString(), project.toString()).ingest(List.of()))
                .as("a project of ANOTHER organization is a misconfiguration")
                .isInstanceOf(AlertingNotConfiguredException.class);
    }

    @Test
    void withoutATokenTheWebhookDoesNotExist() {
        var controller = new AlertmanagerWebhookController(service("", ""), "");
        var response = controller.receive("NexusWebhook anything", new AlertmanagerWebhook("firing", List.of()));
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @ParameterizedTest
    @CsvSource({"critical,SEV1", "CRITICAL,SEV1", "high,SEV2", "warning,SEV3", "info,SEV4", "'',SEV4"})
    void severityMapping(String label, IncidentSeverity expected) {
        var alert = new AlertIngestionService.Alert("firing", "ab", Map.of("severity", label), Map.of());
        assertThat(AlertIngestionService.severity(alert)).isEqualTo(expected);
    }

    @Test
    void titleIsNameAndSummaryCappedAt200() {
        assertThat(AlertIngestionService.title(new AlertIngestionService.Alert("firing", "ab",
                Map.of("alertname", "X"), Map.of("summary", " y ")))).isEqualTo("X: y");
        assertThat(AlertIngestionService.title(new AlertIngestionService.Alert("firing", "ab", null, null)))
                .isEqualTo("Alert");
        assertThat(AlertIngestionService.title(new AlertIngestionService.Alert("firing", "ab", Map.of("alertname", "A"),
                Map.of("summary", "s".repeat(500))))).hasSize(200);
    }
}
