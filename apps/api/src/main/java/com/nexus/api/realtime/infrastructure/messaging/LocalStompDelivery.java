package com.nexus.api.realtime.infrastructure.messaging;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Hands an envelope to THIS instance's STOMP broker (ADR-031/032). The
 * outbound interceptor still re-checks access and token expiry per session.
 */
@Component
public class LocalStompDelivery {

    private final SimpMessagingTemplate messaging;

    public LocalStompDelivery(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    public void deliver(RealtimeEnvelope envelope) {
        switch (envelope.kind()) {
            case RealtimeEnvelope.PROJECT ->
                    messaging.convertAndSend("/topic/projects/" + envelope.target(), (Object) envelope.payload());
            case RealtimeEnvelope.USER ->
                    messaging.convertAndSendToUser(envelope.target().toString(), "/queue/notifications",
                            (Object) envelope.payload());
            default -> throw new IllegalArgumentException("unknown realtime envelope kind " + envelope.kind());
        }
    }
}
