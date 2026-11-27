package com.nexus.api.shared.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;

class BestEffortRedisPublisherTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-27T10:00:00Z"));
    private final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final AtomicBoolean hung = new AtomicBoolean();
    private BestEffortRedisPublisher publisher;

    private BestEffortRedisPublisher publisher() {
        doAnswer(call -> {
            if (hung.get()) {
                Thread.sleep(300);   // the command timeout, shortened
                throw new QueryTimeoutException("timeout");
            }
            sent.add(call.getArgument(1));
            return 1L;
        }).when(redis).convertAndSend(anyString(), anyString());
        publisher = new BestEffortRedisPublisher("test-publish", redis, meters, Duration.ofSeconds(5), clock);
        return publisher;
    }

    @AfterEach
    void stop() {
        if (publisher != null) {
            publisher.destroy();
        }
    }

    private void flush() throws InterruptedException {
        // The executor has ONE thread: a task queued last runs after everything queued before it.
        CountDownLatch done = new CountDownLatch(1);
        doneMarker(done);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    }

    private void doneMarker(CountDownLatch done) {
        try {
            var field = BestEffortRedisPublisher.class.getDeclaredField("executor");
            field.setAccessible(true);
            ((java.util.concurrent.Executor) field.get(publisher)).execute(done::countDown);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void publishesInOrderOnItsOwnThread() throws Exception {
        publisher();
        for (int i = 0; i < 20; i++) {
            publisher.publish("c", "m" + i);
        }
        flush();
        assertThat(sent).containsExactlyElementsOf(java.util.stream.IntStream.range(0, 20).mapToObj(i -> "m" + i).toList());
    }

    @Test
    void aHungRedisNeverMakesTheCallerWaitAndOpensTheBreaker() throws Exception {
        publisher();
        hung.set(true);
        long started = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            publisher.publish("c", "m" + i);
        }
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("the caller (afterCommit) never waits")
                .isLessThan(Duration.ofMillis(200));
        flush();
        // ONE probe paid the timeout; the other 49 were dropped by the open breaker without asking Redis.
        assertThat(meters.counter("nexus.pubsub.dropped", "listener", "test-publish").count()).isEqualTo(50);
        org.mockito.Mockito.verify(redis, org.mockito.Mockito.times(1)).convertAndSend(anyString(), anyString());

        hung.set(false);
        now.set(now.get().plusSeconds(6));   // breaker half-open: the next message probes
        publisher.publish("c", "back");
        flush();
        assertThat(sent).containsExactly("back");
    }
}
