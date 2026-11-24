package com.nexus.api.realtime.infrastructure.messaging;

import com.nexus.api.shared.application.realtime.RealtimePublisher;
import java.util.Map;
import java.util.UUID;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** {@link RealtimePublisher} over the in-memory STOMP broker; sends after commit (ADR-031). */
@Component
public class StompRealtimePublisher implements RealtimePublisher {

    private final SimpMessagingTemplate messaging;

    public StompRealtimePublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    @Override
    public void toProject(UUID projectId, Map<String, Object> payload) {
        afterCommit(() -> messaging.convertAndSend("/topic/projects/" + projectId, (Object) payload));
    }

    @Override
    public void toUserNotifications(UUID userId, Map<String, Object> payload) {
        afterCommit(() -> messaging.convertAndSendToUser(userId.toString(), "/queue/notifications", (Object) payload));
    }

    private static void afterCommit(Runnable send) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }
}
