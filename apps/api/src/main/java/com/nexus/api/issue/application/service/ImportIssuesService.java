package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.command.ImportIssuesCommand;
import com.nexus.api.issue.application.event.IssueImported;
import com.nexus.api.issue.application.event.LabelCreated;
import com.nexus.api.issue.domain.model.ImportSource;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.model.Label;
import com.nexus.api.issue.domain.repository.IssueImportRefRepository;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.issue.domain.repository.LabelRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectArchivedException;
import com.nexus.api.project.application.service.ProjectIssueKeys;
import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports one batch of issues from another platform (ADR-074). Project managers only: an import
 * creates labels, and sets the first status and the creation date.
 *
 * <p>All or nothing per batch, under the project row lock. Two imports of the same file wait for
 * each other, and the second one sees what the first one committed. So a batch can always be sent
 * again after a lost answer, with no Idempotency-Key.
 *
 * <p>Nobody is linked: authors and assignees of another platform are never matched to accounts
 * here. The person who imports is the creator.
 */
@Service
public class ImportIssuesService {

    /** Listing a project's labels is not paginated (ADR-016): an import must not make it huge. */
    static final int MAX_PROJECT_LABELS = 200;

    private final ProjectAccessService projectAccessService;
    private final ProjectIssueKeys projectIssueKeys;
    private final IssueRepository issueRepository;
    private final LabelRepository labelRepository;
    private final IssueImportRefRepository importRefs;
    private final ApplicationEventPublisher eventPublisher;

    public ImportIssuesService(ProjectAccessService projectAccessService, ProjectIssueKeys projectIssueKeys,
                               IssueRepository issueRepository, LabelRepository labelRepository,
                               IssueImportRefRepository importRefs, ApplicationEventPublisher eventPublisher) {
        this.projectAccessService = projectAccessService;
        this.projectIssueKeys = projectIssueKeys;
        this.issueRepository = issueRepository;
        this.labelRepository = labelRepository;
        this.importRefs = importRefs;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public ImportResult handle(ImportIssuesCommand command) {
        UUID projectId = command.projectId();
        var project = command.dryRun() ? projectAccessService.refForManager(projectId, command.callerId())
                : projectAccessService.lockForManagedOperationalWrite(projectId, command.callerId());
        if (project.archived()) {
            throw new ProjectArchivedException();
        }
        ImportSource source = ImportSource.parse(command.source());
        Set<String> known = alreadyHere(projectId, source,
                command.items().stream().map(ImportIssuesCommand.Item::externalId).toList());

        Map<String, Label> labels = new HashMap<>();
        List<Label> existingLabels = labelRepository.findByProject(projectId);
        existingLabels.forEach(label -> labels.put(label.name(), label));
        Map<String, Label> newLabels = new LinkedHashMap<>();
        List<Outcome> outcomes = new ArrayList<>();
        for (ImportIssuesCommand.Item item : command.items()) {
            if (!known.add(item.externalId())) {   // imported before, or twice in this batch
                outcomes.add(new Outcome(item.externalId(), false, null));
                continue;
            }
            // Checked the same way in a dry run, so the preview finds what the import would refuse.
            IssueStatus status = item.status() == null ? IssueStatus.BACKLOG : IssueStatus.parse(item.status());
            IssuePriority priority = item.priority() == null ? null : IssuePriority.parse(item.priority());
            Set<Label> itemLabels = new LinkedHashSet<>();
            for (ImportIssuesCommand.ItemLabel label : item.labels()) {
                itemLabels.add(labels.computeIfAbsent(label.name().trim(),
                        name -> resolve(command, name, label.color(), newLabels, existingLabels.size())));
            }
            int number = command.dryRun() ? 1 : projectIssueKeys.takeNextNumber(projectId);
            Issue issue = Issue.imported(projectId, number, item.title(), item.description(), status, priority,
                    command.callerId(), item.createdAt());
            if (command.dryRun()) {
                outcomes.add(new Outcome(item.externalId(), true, null));
                continue;
            }
            Issue saved = issueRepository.save(issue);
            importRefs.add(projectId, source, item.externalId(), saved.id());
            itemLabels.forEach(label -> labelRepository.attach(saved.id(), label.id()));
            eventPublisher.publishEvent(new IssueImported(projectId, saved.id(), source.name(), command.callerId(),
                    Instant.now()));
            outcomes.add(new Outcome(item.externalId(), true, project.key() + "-" + number));
        }
        return new ImportResult(outcomes, newLabels.values().stream().map(Label::name).toList());
    }

    /** Importing an export back into its own project must not copy every issue, so NEXUS ids are looked up too. */
    private Set<String> alreadyHere(UUID projectId, ImportSource source, List<String> externalIds) {
        Set<String> known = new HashSet<>(importRefs.findImported(projectId, source, externalIds));
        if (source == ImportSource.NEXUS) {
            issueRepository.findAllByIds(externalIds.stream().map(ImportIssuesService::issueId).toList()).stream()
                    .filter(issue -> issue.projectId().equals(projectId))   // never another project's issue
                    .forEach(issue -> known.add(issue.id().toString()));
        }
        return known;
    }

    private static UUID issueId(String externalId) {
        try {
            UUID id = UUID.fromString(externalId);
            if (id.toString().equals(externalId)) {   // "1-1-1-1-1" also parses
                return id;
            }
        } catch (IllegalArgumentException notAnId) {
            // refused below
        }
        throw new DomainValidationException("With the source NEXUS, externalId must be the id of the exported issue.");
    }

    /** The project's label with this name (PostgreSQL decides what "same name" is), or a new one. */
    private Label resolve(ImportIssuesCommand command, String name, String color, Map<String, Label> newLabels,
                          int existingCount) {
        Label existing = labelRepository.findByProjectAndName(command.projectId(), name).orElse(null);
        if (existing != null) {
            return existing;
        }
        Label created = Label.create(command.projectId(), name, color);
        if (command.dryRun()) {
            // Not saved, so the database cannot match "Bug" with "bug" for us.
            Label same = newLabels.putIfAbsent(name.toLowerCase(Locale.ROOT), created);
            if (same != null) {
                return same;
            }
        } else {
            newLabels.put(created.id().toString(), created);
        }
        if (existingCount + newLabels.size()
                > MAX_PROJECT_LABELS) {
            throw new LabelLimitReachedException();
        }
        if (!command.dryRun()) {
            labelRepository.save(created);
            eventPublisher.publishEvent(new LabelCreated(command.projectId(), created.id(), Instant.now()));
        }
        return created;
    }

    /** {@code created} false = already imported (nothing done). {@code key} only when an issue was really created. */
    public record Outcome(String externalId, boolean created, String key) {
    }

    public record ImportResult(List<Outcome> items, List<String> newLabels) {
    }
}
