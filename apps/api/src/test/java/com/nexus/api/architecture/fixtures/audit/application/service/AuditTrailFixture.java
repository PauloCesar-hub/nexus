package com.nexus.api.architecture.fixtures.audit.application.service;

import com.nexus.api.architecture.fixtures.domain.event.FixtureEvent;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** The ADR-024 exception: a BEFORE_COMMIT listener in an audit application package. Not a Spring bean. */
public class AuditTrailFixture {

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(FixtureEvent event) {
    }
}
