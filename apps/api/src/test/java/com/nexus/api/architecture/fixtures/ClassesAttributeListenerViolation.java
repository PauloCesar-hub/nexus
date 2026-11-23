package com.nexus.api.architecture.fixtures;

import com.nexus.api.architecture.fixtures.domain.event.FixtureEvent;
import org.springframework.context.event.EventListener;

/** WRONG on purpose: domain event declared via classes=..., no parameter. Not a Spring bean. */
public class ClassesAttributeListenerViolation {

    @EventListener(classes = FixtureEvent.class)
    public void on() {
    }
}
