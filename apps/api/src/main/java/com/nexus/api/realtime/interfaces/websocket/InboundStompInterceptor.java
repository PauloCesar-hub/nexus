package com.nexus.api.realtime.interfaces.websocket;

import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.InvalidTokenException;
import com.nexus.api.shared.security.TokenValidator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Inbound STOMP frames (ADR-031):
 * <ul>
 *   <li>CONNECT must carry {@code Authorization: Bearer <access token>} (a frame
 *       header, never the URL - URLs end up in proxy logs). Same validation as
 *       HTTP: our HS256 tokens or the external IdP's (ADR-009/021).</li>
 *   <li>SUBSCRIBE only to {@code /topic/projects/{id}} the user can see, or to
 *       {@code /user/queue/notifications}; anything else is refused.</li>
 *   <li>SEND is refused: clients only listen in this version.</li>
 *   <li>Any frame after the access token expired is refused.</li>
 * </ul>
 * A refusal throws: Spring answers with an ERROR frame and closes the session.
 */
@Component
public class InboundStompInterceptor implements ChannelInterceptor {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final TokenValidator tokenValidator;
    private final StompAccess access;
    private final StompSessions sessions;

    public InboundStompInterceptor(TokenValidator tokenValidator, StompAccess access, StompSessions sessions) {
        this.tokenValidator = tokenValidator;
        this.access = access;
        this.sessions = sessions;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        if (command == StompCommand.CONNECT) {
            StompUser user = authenticate(accessor.getFirstNativeHeader("Authorization"));
            accessor.setUser(user);
            sessions.connected(accessor.getSessionId(), user);
            return message;
        }
        if (command == StompCommand.DISCONNECT) {
            return message;
        }
        if (!(accessor.getUser() instanceof StompUser user)) {
            throw new MessageDeliveryException("not authenticated");
        }
        if (user.expired(Instant.now())) {
            throw new MessageDeliveryException("access token expired: reconnect with a fresh one");
        }
        switch (command) {
            case SUBSCRIBE -> {
                if (!access.allowed(user.userId(), accessor.getDestination())) {
                    throw new MessageDeliveryException("subscription not allowed");
                }
            }
            case SEND -> throw new MessageDeliveryException("clients cannot send messages");
            default -> {
                // UNSUBSCRIBE, ACK, NACK...: harmless
            }
        }
        return message;
    }

    private StompUser authenticate(String header) {
        if (header == null || !header.startsWith("Bearer ")) {
            throw new MessageDeliveryException("missing Authorization: Bearer <token> in CONNECT");
        }
        String token = header.substring("Bearer ".length()).trim();
        AuthenticatedPrincipal principal;
        try {
            principal = tokenValidator.validate(token);
        } catch (InvalidTokenException invalid) {
            throw new MessageDeliveryException("invalid or expired token");
        }
        return new StompUser(principal.userId(), expiryOf(token));
    }

    /** The token was just VERIFIED; reading its {@code exp} from the payload is safe. */
    static Instant expiryOf(String verifiedToken) {
        String[] parts = verifiedToken.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        return Instant.ofEpochSecond(JSON.readTree(payload).get("exp").asLong());
    }
}
