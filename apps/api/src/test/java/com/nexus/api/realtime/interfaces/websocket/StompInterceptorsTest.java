package com.nexus.api.realtime.interfaces.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nexus.api.shared.security.TokenValidator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

/** ADR-031: what the access token's expiry does to a long-lived STOMP session. */
class StompInterceptorsTest {

    private final StompAccess access = mock(StompAccess.class);

    @Test
    void anExpiredSessionGetsNoMoreMessages() {
        when(access.allowed(any(), any())).thenReturn(true);
        OutboundStompInterceptor outbound = new OutboundStompInterceptor(access, new StompSessions());
        assertThat(outbound.preSend(message(new StompUser(UUID.randomUUID(), Instant.now().plusSeconds(60))), null))
                .isNotNull();
        assertThat(outbound.preSend(message(new StompUser(UUID.randomUUID(), Instant.now().minusSeconds(1))), null))
                .as("expired: dropped").isNull();
    }

    @Test
    void anExpiredSessionCannotSubscribe() {
        when(access.allowed(any(), any())).thenReturn(true);
        InboundStompInterceptor inbound = new InboundStompInterceptor(mock(TokenValidator.class), access, new StompSessions());
        StompHeaderAccessor subscribe = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        subscribe.setDestination("/user/queue/notifications");
        subscribe.setUser(new StompUser(UUID.randomUUID(), Instant.now().minusSeconds(1)));
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], subscribe.getMessageHeaders());
        assertThatThrownBy(() -> inbound.preSend(frame, null)).isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void theExpiryIsReadFromTheVerifiedTokensExpClaim() {
        long exp = Instant.now().plusSeconds(900).getEpochSecond();
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"sub\":\"x\",\"exp\":" + exp + "}").getBytes(StandardCharsets.UTF_8));
        assertThat(InboundStompInterceptor.expiryOf("h." + payload + ".s")).isEqualTo(Instant.ofEpochSecond(exp));
    }

    private static Message<byte[]> message(StompUser user) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setDestination("/topic/projects/" + UUID.randomUUID());
        accessor.setUser(user);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
