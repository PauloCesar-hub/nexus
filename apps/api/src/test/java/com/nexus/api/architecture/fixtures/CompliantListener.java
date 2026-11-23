package com.nexus.api.architecture.fixtures;

import com.nexus.api.architecture.fixtures.domain.event.FixtureEvent;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.event.TransactionalEventListener;

/** RIGHT: after-commit domain listener; plain listener only for non-domain events. Not a Spring bean. */
public class CompliantListener {

    @TransactionalEventListener
    public void onDomain(FixtureEvent event) {
    }

    @EventListener
    public void onFrameworkEvent(org.springframework.boot.context.event.ApplicationReadyEvent event) {
    }
}
