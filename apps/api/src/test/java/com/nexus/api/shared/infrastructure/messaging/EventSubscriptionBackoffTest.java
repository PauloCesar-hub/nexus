package com.nexus.api.shared.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

/** Chaos F4 (ADR-066): exponential backoff with jitter, a budget longer than an outage. */
class EventSubscriptionBackoffTest {

    private static EventSubscription subscription(int attempts, Duration first) {
        return new EventSubscription("q", List.of("issue.IssueCreated"), mock(IntegrationEventConsumer.class),
                attempts, first);
    }

    @Test
    void delaysGrowThreeTimesUpToTenMinutes() {
        EventSubscription s = subscription(8, Duration.ofSeconds(10));
        assertThat(List.of(1, 2, 3, 4, 5, 6, 7).stream().map(s::retryDelay).toList()).containsExactly(
                Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(90), Duration.ofSeconds(270),
                Duration.ofMinutes(10), Duration.ofMinutes(10), Duration.ofMinutes(10));
        assertThat(s.retryTiers()).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(30),
                Duration.ofSeconds(90), Duration.ofSeconds(270), Duration.ofMinutes(10));
    }

    @Test
    void theProductionBudgetOutlastsTheChaosOutageByFar() {
        // Notifications and deployments: 8 attempts from 10 s. The 13.3 outage that reached the DLQ lasted 60 s.
        EventSubscription s = subscription(8, Duration.ofSeconds(10));
        Duration budget = List.of(1, 2, 3, 4, 5, 6, 7).stream().map(s::retryDelay).reduce(Duration.ZERO, Duration::plus);
        assertThat(budget).isGreaterThan(Duration.ofMinutes(30));
        // Jitter shortens each wait by at most 25 %: still well over the outage.
        assertThat(budget.multipliedBy(3).dividedBy(4)).isGreaterThan(Duration.ofMinutes(20));
    }

    @Test
    void oneAttemptHasNoRetryQueue() {
        assertThat(subscription(1, Duration.ofSeconds(10)).retryTiers()).isEmpty();
    }

    @Test
    void queueNamesCarryTheirDelay() {
        assertThat(EventTopology.retryQueue("nexus.notifications", Duration.ofSeconds(30)))
                .isEqualTo("nexus.notifications.retry.30000ms");
    }

    @RepeatedTest(50)
    void jitterIsUpTo25PercentSoonerNeverLater() {
        long jittered = SubscriptionListener.jittered(Duration.ofSeconds(10));
        assertThat(jittered).isBetween(7_500L, 10_000L);
    }
}
