package com.nexus.api.shared.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** ROADMAP 13.2 / ADR-064: a Pub/Sub listener gets ONE reused thread and a bounded queue, never a thread per message. */
class PubSubListenerExecutorsTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private ThreadPoolTaskExecutor executor;

    @AfterEach
    void stop() {
        if (executor != null) {
            executor.shutdown();
        }
    }

    @Test
    void manyMessagesRunOnOneReusedThreadInPublishOrder() throws InterruptedException {
        executor = start(100);
        Set<String> threads = ConcurrentHashMap.newKeySet();
        List<Integer> seen = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(50);
        for (int i = 0; i < 50; i++) {
            int n = i;
            executor.execute(() -> {
                threads.add(Thread.currentThread().getName());
                seen.add(n);
                done.countDown();
            });
        }
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).containsExactly("test-listener-1");
        assertThat(seen).isSorted().hasSize(50);
    }

    @Test
    void aFullQueueDropsAndCountsInsteadOfBlockingOrThrowing() throws InterruptedException {
        executor = start(2);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch running = new CountDownLatch(1);
        executor.execute(() -> {
            running.countDown();
            await(release);
        });
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
        executor.execute(() -> { });   // queued
        executor.execute(() -> { });   // queued: the queue is now full
        assertThatCode(() -> {
            executor.execute(() -> { });
            executor.execute(() -> { });
        }).doesNotThrowAnyException();
        assertThat(meters.counter("nexus.pubsub.dropped", "listener", "test-listener").count()).isEqualTo(2.0);
        release.countDown();
    }

    private ThreadPoolTaskExecutor start(int capacity) {
        ThreadPoolTaskExecutor created = PubSubListenerExecutors.bounded("test-listener", capacity, meters);
        created.initialize();
        return created;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
