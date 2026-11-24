package com.nexus.api.shared.application.mail;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Sends mail only AFTER the surrounding transaction commits, and off the
 * request thread (ADR-019).
 *
 * <ul>
 *   <li>After commit: a rolled-back registration or reset must not e-mail a
 *       link to a token that does not exist.</li>
 *   <li>Asynchronous: SMTP latency must not show in response times - on
 *       {@code /auth/password/forgot} that difference would tell an attacker
 *       which addresses have an account.</li>
 *   <li>Not via domain events: the message carries a one-time secret, and
 *       events may later be persisted (outbox). The secret lives only in
 *       memory and in the e-mail.</li>
 * </ul>
 *
 * Delivery is best-effort: a failure is logged (without the body) and the
 * user can ask for a new link. A durable outbox is ROADMAP Phase 3.
 */
@Component
public class TransactionalMailer {

    private static final Logger log = LoggerFactory.getLogger(TransactionalMailer.class);

    private final MailSender mailSender;
    private final Executor executor;

    private final Counter queueRejections;

    public TransactionalMailer(MailSender mailSender, @Qualifier("applicationTaskExecutor") Executor executor,
                               MeterRegistry registry) {
        this.mailSender = mailSender;
        this.executor = executor;
        this.queueRejections = registry.counter("nexus.mail.queue.rejections");
    }

    public void sendAfterCommit(MailMessage message) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("sendAfterCommit requires an active transaction");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    executor.execute(() -> deliver(message));
                } catch (RejectedExecutionException rejected) {
                    queueRejections.increment();
                    log.warn("mail delivery could not be queued: {}", message);
                }
            }
        });
    }

    private void deliver(MailMessage message) {
        try {
            mailSender.send(message);
        } catch (RuntimeException failure) {
            log.warn("mail delivery failed: {} ({})", message, failure.getClass().getSimpleName());
        }
    }
}
