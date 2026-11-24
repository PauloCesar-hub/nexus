package com.nexus.api.shared.infrastructure.outbox;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

/**
 * Logical type name <-> class, for every {@link IntegrationEvent} on the
 * classpath (ADR-025). Rows store the simple name, so moving an event to
 * another package does not orphan rows in flight; two events with the same
 * simple name fail startup.
 */
@Component
public class IntegrationEventTypes {

    private final Map<String, Class<? extends IntegrationEvent>> byName = new HashMap<>();

    public IntegrationEventTypes() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(
                    org.springframework.beans.factory.annotation.AnnotatedBeanDefinition definition) {
                return definition.getMetadata().isIndependent() && definition.getMetadata().isConcrete();
            }
        };
        scanner.addIncludeFilter(new AssignableTypeFilter(IntegrationEvent.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.nexus.api")) {
            Class<? extends IntegrationEvent> type = ClassUtils.resolveClassName(candidate.getBeanClassName(),
                    getClass().getClassLoader()).asSubclass(IntegrationEvent.class);
            Class<?> clash = byName.put(type.getSimpleName(), type);
            if (clash != null && clash != type) {
                throw new IllegalStateException("two integration events named " + type.getSimpleName() + ": " + clash
                        + " and " + type + " (ADR-025)");
            }
        }
    }

    public String nameOf(IntegrationEvent event) {
        String name = event.getClass().getSimpleName();
        if (byName.get(name) != event.getClass()) {
            throw new IllegalStateException("unregistered integration event " + event.getClass());
        }
        return name;
    }

    /**
     * Broker routing key {@code <context>.<EventType>} (ADR-027), e.g. {@code issue.IssueCreated},
     * so subscribers bind by context ({@code issue.*}) or by event.
     */
    public String routingKeyOf(String name) {
        Class<? extends IntegrationEvent> type = typeOf(name)
                .orElseThrow(() -> new IllegalStateException("unknown event type " + name));
        String pkg = type.getPackageName();   // com.nexus.api.<context>.application.event
        String context = pkg.substring("com.nexus.api.".length(), pkg.indexOf(".application.event"));
        return context + "." + name;
    }

    public Optional<Class<? extends IntegrationEvent>> typeOf(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    public int size() {
        return byName.size();
    }
}
