package com.nexus.api.shared.security;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * THE place that records who / which tenant / which event a unit of work is
 * about (ROADMAP 9.1, ADR-044) - in BOTH outputs at once, so logs and traces
 * can never disagree:
 * <ul>
 *   <li>the logging MDC ({@code user_id}, {@code tenant_id}, {@code event_id}),
 *       next to Micrometer's {@code traceId}/{@code spanId};</li>
 *   <li>attributes of the CURRENT span ({@code user.id}, {@code nexus.tenant_id},
 *       {@code nexus.event_id}) - the HTTP server span for a request, the
 *       {@code nexus.event.delivery} span for an event. No-op without a span.</li>
 * </ul>
 * Ids only - never an e-mail or a name (they would end up in a tracing backend).
 * Clearing is the caller's job, in a finally (thread pools reuse threads).
 */
public final class RequestContextTags {

    public static final String USER_MDC = "user_id";
    public static final String TENANT_MDC = "tenant_id";
    public static final String EVENT_MDC = "event_id";

    static final AttributeKey<String> USER_ATTRIBUTE = AttributeKey.stringKey("user.id");
    static final AttributeKey<String> TENANT_ATTRIBUTE = AttributeKey.stringKey("nexus.tenant_id");
    static final AttributeKey<String> EVENT_ATTRIBUTE = AttributeKey.stringKey("nexus.event_id");

    private RequestContextTags() {
    }

    public static void user(UUID userId) {
        tag(USER_MDC, USER_ATTRIBUTE, userId);
    }

    public static void tenant(UUID organizationId) {
        tag(TENANT_MDC, TENANT_ATTRIBUTE, organizationId);
    }

    public static void event(UUID eventId) {
        tag(EVENT_MDC, EVENT_ATTRIBUTE, eventId);
    }

    /** Removes user and event from the MDC; the tenant is cleared by {@link TenantContext#clear()}. */
    public static void clearUserAndEvent() {
        MDC.remove(USER_MDC);
        MDC.remove(EVENT_MDC);
    }

    private static void tag(String mdcKey, AttributeKey<String> attribute, UUID value) {
        String text = value.toString();
        MDC.put(mdcKey, text);
        Span.current().setAttribute(attribute, text);
    }
}
