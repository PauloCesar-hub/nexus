package com.nexus.api.realtime.interfaces.websocket;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * Session id -> authenticated user (ADR-031). Messages the broker sends to a
 * session carry only its session id, not the user - the outbound check needs
 * this map to know whom it is delivering to (found by test: without it every
 * message was dropped). Filled on CONNECT, removed on disconnect.
 */
@Component
public class StompSessions {

    private final Map<String, StompUser> bySession = new ConcurrentHashMap<>();

    void connected(String sessionId, StompUser user) {
        bySession.put(sessionId, user);
    }

    Optional<StompUser> userOf(String sessionId) {
        return sessionId == null ? Optional.empty() : Optional.ofNullable(bySession.get(sessionId));
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        bySession.remove(event.getSessionId());
    }

    int size() {
        return bySession.size();
    }
}
