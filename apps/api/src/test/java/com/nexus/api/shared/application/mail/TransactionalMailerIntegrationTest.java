package com.nexus.api.shared.application.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.Mailpit;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

/** ADR-019: account e-mails leave only after the transaction commits - never on rollback. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class TransactionalMailerIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private TransactionalMailer mailer;

    @Autowired
    private TransactionTemplate transactions;

    private final Mailpit mail = mailpit();

    @Test
    void committedTransactionSendsTheMail() {
        String to = "commit-" + UUID.randomUUID() + "@example.com";
        transactions.executeWithoutResult(status -> mailer.sendAfterCommit(new MailMessage(to, "committed", "body")));
        assertThat(mail.await(to, "committed").text()).contains("body");
    }

    @Test
    void rolledBackTransactionSendsNothing() {
        String to = "rollback-" + UUID.randomUUID() + "@example.com";
        transactions.executeWithoutResult(status -> {
            mailer.sendAfterCommit(new MailMessage(to, "rolled back", "body"));
            status.setRollbackOnly();
        });
        Mailpit.settle();
        assertThat(mail.count(to)).isZero();
    }

    @Test
    void queueRejectionDoesNotEscapeACommittedTransaction() {
        var registry = new SimpleMeterRegistry();
        try {
            TransactionalMailer saturated = new TransactionalMailer(
                    message -> { throw new AssertionError("mail must remain asynchronous"); },
                    task -> { throw new RejectedExecutionException("queue full"); }, registry);

            transactions.executeWithoutResult(status ->
                    saturated.sendAfterCommit(new MailMessage("reject@example.com", "rejected", "secret")));

            assertThat(registry.get("nexus.mail.queue.rejections").counter().count()).isEqualTo(1);
        } finally {
            registry.close();
        }
    }

    @Test
    void outsideATransactionItRefusesInsteadOfSendingImmediately() {
        assertThatThrownBy(() -> mailer.sendAfterCommit(new MailMessage("x@example.com", "s", "b")))
                .isInstanceOf(IllegalStateException.class);
    }
}
