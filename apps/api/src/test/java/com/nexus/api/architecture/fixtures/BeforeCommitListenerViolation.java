package com.nexus.api.architecture.fixtures;

import com.nexus.api.architecture.fixtures.domain.event.FixtureEvent;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** WRONG on purpose: BEFORE_COMMIT can still roll back the business write. Not a Spring bean. */
public class BeforeCommitListenerViolation {

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(FixtureEvent event) {
    }
}
