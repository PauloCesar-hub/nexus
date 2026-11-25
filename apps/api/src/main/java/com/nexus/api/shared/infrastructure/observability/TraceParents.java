package com.nexus.api.shared.infrastructure.observability;

import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import java.util.HashMap;
import java.util.Map;

/**
 * Carries a trace across the asynchronous hops of the event pipeline (ROADMAP
 * 9.2, ADR-045) as a W3C {@code traceparent} - the standard, so any tool reads
 * it: stored on the outbox row when the event is written, put in the AMQP
 * header when it is published, and resumed around the delivery, whose span
 * then becomes a CHILD of the original request's span.
 */
public final class TraceParents {

    public static final String HEADER = "traceparent";

    private static final TextMapGetter<Map<String, String>> GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Map<String, String> carrier) {
            return carrier.keySet();
        }

        @Override
        public String get(Map<String, String> carrier, String key) {
            return carrier == null ? null : carrier.get(key);
        }
    };

    private TraceParents() {
    }

    /** The current span as a traceparent; null when there is no valid (sampled or not) span. */
    public static String current() {
        Map<String, String> carrier = new HashMap<>();
        W3CTraceContextPropagator.getInstance().inject(Context.current(), carrier, Map::put);
        return carrier.get(HEADER);
    }

    /**
     * Makes {@code traceparent} the current context until the scope closes: spans started inside are
     * its children. Null or malformed = no parent (a fresh trace) - never an error: tracing must not
     * break delivery.
     */
    public static Scope resume(String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return Scope.noop();
        }
        Context extracted = W3CTraceContextPropagator.getInstance()
                .extract(Context.root(), Map.of(HEADER, traceparent), GETTER);
        return extracted.makeCurrent();
    }
}
