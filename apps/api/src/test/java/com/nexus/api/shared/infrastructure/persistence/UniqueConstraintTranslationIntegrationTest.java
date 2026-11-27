package com.nexus.api.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.identity.application.service.EmailAlreadyInUseException;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.organization.application.service.SlugAlreadyInUseException;
import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.organization.domain.valueobject.Slug;
import com.nexus.api.project.application.service.ProjectKeyAlreadyInUseException;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ROADMAP 1.3, deterministic half: simulates the losing side of a race by
 * skipping the services' {@code existsBy...} pre-check and inserting a
 * duplicate straight through the repository. The unique constraint must
 * surface as the SAME domain exception the pre-check throws (-> 409), and
 * only for that constraint: other integrity violations are bugs and must
 * stay loud.
 *
 * <p>Each insert runs in its own transaction, like two concurrent requests.
 */
@SpringBootTest
class UniqueConstraintTranslationIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void duplicateEmailInsertBecomesEmailAlreadyInUse() {
        Email email = Email.of("race-" + UUID.randomUUID() + "@example.com");
        inTx(() -> userRepository.save(User.register(email, "hash", "First")));

        assertThatThrownBy(() -> inTx(() -> userRepository.save(User.register(email, "hash", "Second"))))
                .isInstanceOf(EmailAlreadyInUseException.class);
    }

    /**
     * An expected 409 race logs nothing. PostgreSQL's message carries the duplicate VALUE
     * ("Key (email)=(...) already exists"), so a logged violation puts an e-mail in the logs. Hibernate
     * 7 moved this logging from SqlExceptionHelper to {@code org.hibernate.orm.jdbc.error} (found by
     * the load test, ROADMAP 13.2): the old logger level no longer silenced it.
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void anExpectedDuplicateLogsNeitherTheValueNorAJdbcError(CapturedOutput output) {
        String address = "race-log-" + UUID.randomUUID() + "@example.com";
        Email email = Email.of(address);
        inTx(() -> userRepository.save(User.register(email, "hash", "First")));

        assertThatThrownBy(() -> inTx(() -> userRepository.save(User.register(email, "hash", "Second"))))
                .isInstanceOf(EmailAlreadyInUseException.class);
        assertThat(output.getAll()).doesNotContain(address).doesNotContain("org.hibernate.orm.jdbc.error")
                .doesNotContain("HHH000247");
    }

    @Test
    void duplicateSlugInsertBecomesSlugAlreadyInUse() {
        Slug slug = Slug.of("race-" + UUID.randomUUID().toString().substring(0, 8));
        inTx(() -> organizationRepository.save(Organization.create("First", slug)));

        assertThatThrownBy(() -> inTx(() -> organizationRepository.save(Organization.create("Second", slug))))
                .isInstanceOf(SlugAlreadyInUseException.class);
    }

    @Test
    void duplicateProjectKeyInSameOrgBecomesProjectKeyAlreadyInUse() {
        Organization org = inTx(() -> organizationRepository.save(
                Organization.create("Org", Slug.of("race-" + UUID.randomUUID().toString().substring(0, 8)))));
        ProjectKey key = ProjectKey.of("RACE");
        inTx(() -> projectRepository.save(Project.create(org.id(), "First", key, null)));

        assertThatThrownBy(() -> inTx(() -> projectRepository.save(Project.create(org.id(), "Second", key, null))))
                .isInstanceOf(ProjectKeyAlreadyInUseException.class);
    }

    @Test
    void otherIntegrityViolationsAreNotDisguisedAsConflicts() {
        // FK violation (organization does not exist): a bug, must NOT become a 409.
        assertThatThrownBy(() -> inTx(() -> projectRepository.save(
                        Project.create(UUID.randomUUID(), "Orphan", ProjectKey.of("ORPH"), null))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .isNotInstanceOf(ProjectKeyAlreadyInUseException.class);
    }

    private <T> T inTx(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }
}
