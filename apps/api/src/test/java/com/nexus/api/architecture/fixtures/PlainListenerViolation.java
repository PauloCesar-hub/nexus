package com.nexus.api.architecture.fixtures;

import com.nexus.api.architecture.fixtures.domain.event.FixtureEvent;
import org.springframework.context.event.EventListener;

/** WRONG on purpose: plain listener for a domain event. Not a Spring bean. */
public class PlainListenerViolation {

    @EventListener
    public void on(FixtureEvent event) {
    }
}
