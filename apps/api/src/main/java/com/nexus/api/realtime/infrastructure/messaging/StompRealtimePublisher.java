package com.nexus.api.realtime.infrastructure.messaging;

import com.nexus.api.shared.application.realtime.RealtimePublisher;
import com.nexus.api.shared.config.RuntimeRoles;
import com.nexus.api.shared.infrastructure.messaging.BestEffortRedisPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link RealtimePublisher} (ADR-031/032). After commit, either:
 * <ul>
 *   <li>{@code fanout=local}: straight to this instance's STOMP broker - only
 *       correct when ONE process serves every socket;</li>
 *   <li>{@code fanout=redis}: PUBLISH on {@value #CHANNEL}; every api instance
 *       is subscribed ({@link RedisFanoutConfig}) and delivers to its own
 *       sessions.</li>
 * </ul>
 * Best-effort: a failed publish is counted and logged once per outage, never thrown - the
 * business transaction already committed, and notifications stay in the database. With Redis,
 * the publish is handed to {@link BestEffortRedisPublisher}: the committing thread never waits
 * for Redis (chaos finding F2, ADR-066).
 */
@Component
public class StompRealtimePublisher implements RealtimePublisher, DisposableBean {

    public static final String CHANNEL = "nexus:realtime";

    private static final Logger log = LoggerFactory.getLogger(StompRealtimePublisher.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final LocalStompDelivery local;
    private final BestEffortRedisPublisher redis;   // null with fanout=local

    public StompRealtimePublisher(LocalStompDelivery local, ObjectProvider<StringRedisTemplate> redis,
                                  RuntimeRoles roles, MeterRegistry meters,
                                  @Value("${nexus.realtime.fanout:local}") String fanout) {
        this.local = local;
        boolean viaRedis = "redis".equalsIgnoreCase(fanout.strip());
        if (!viaRedis && !"local".equalsIgnoreCase(fanout.strip())) {
            throw new IllegalStateException("nexus.realtime.fanout must be local or redis, got '" + fanout + "'");
        }
        this.redis = viaRedis ? new BestEffortRedisPublisher("realtime-publish", redis.getObject(), meters) : null;
        if (!viaRedis && !(roles.api() && roles.worker())) {
            log.warn("realtime fan-out is LOCAL but this instance runs only {} - pushes produced by other processes "
                    + "will never reach these sockets; set nexus.realtime.fanout=redis (ADR-032)",
                    roles.api() ? "api" : "worker");
        }
    }

    @Override
    public void toProject(UUID projectId, Map<String, Object> payload) {
        afterCommit(new RealtimeEnvelope(RealtimeEnvelope.PROJECT, projectId, payload));
    }

    @Override
    public void toUserNotifications(UUID userId, Map<String, Object> payload) {
        afterCommit(new RealtimeEnvelope(RealtimeEnvelope.USER, userId, payload));
    }

    private void afterCommit(RealtimeEnvelope envelope) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(envelope);
                }
            });
        } else {
            send(envelope);
        }
    }

    private void send(RealtimeEnvelope envelope) {
        if (redis != null) {
            redis.publish(CHANNEL, JSON.writeValueAsString(envelope));
            return;
        }
        try {
            local.deliver(envelope);
        } catch (RuntimeException failure) {
            log.warn("realtime push lost ({}): {}", envelope.kind(), failure.getClass().getSimpleName());
        }
    }

    @Override
    public void destroy() {
        if (redis != null) {
            redis.destroy();
        }
    }
}
