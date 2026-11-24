package com.nexus.api.realtime.interfaces.websocket;

import java.time.Instant;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/**
 * Re-checks EVERY outgoing message (ADR-031): a session whose access token
 * expired, or whose user lost access to the project since subscribing, gets
 * nothing. One access check per message per subscriber - ROADMAP 6.4 caches it.
 */
@Component
public class OutboundStompInterceptor implements ChannelInterceptor {

    private final StompAccess access;
    private final StompSessions sessions;

    public OutboundStompInterceptor(StompAccess access, StompSessions sessions) {
        this.access = access;
        this.sessions = sessions;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        SimpMessageHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, SimpMessageHeaderAccessor.class);
        if (accessor == null || accessor.getMessageType() != SimpMessageType.MESSAGE) {
            return message;   // CONNECT_ACK, ERROR, heartbeats...
        }
        StompUser user = accessor.getUser() instanceof StompUser known ? known
                : sessions.userOf(accessor.getSessionId()).orElse(null);
        if (user == null || user.expired(Instant.now())) {
            return null;   // unknown session or expired token: deliver nothing
        }
        String destination = accessor.getDestination();
        // User destinations show up as /user/queue/notifications or, translated per
        // session, /queue/notifications-user<session>: both are the user's own queue.
        boolean ownQueue = destination != null && destination.contains("/queue/notifications");
        return access.allowed(user.userId(), ownQueue ? StompAccess.NOTIFICATIONS : destination) ? message : null;
    }
}
