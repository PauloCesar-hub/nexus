package com.nexus.api.incident.infrastructure.history;

import com.nexus.api.incident.domain.repository.MetricHistory;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** {@code nexus.metrics.history.store} = none (default) | mimir; anything else fails startup (ADR-052). */
@Configuration(proxyBeanMethods = false)
public class MetricHistoryConfig {

    @Bean
    MetricHistory metricHistory(@Value("${nexus.metrics.history.store:none}") String store,
                                @Value("${nexus.metrics.history.mimir.url:http://localhost:9009}") URI url,
                                @Value("${nexus.metrics.history.mimir.timeout:3s}") Duration timeout,
                                MeterRegistry meters) {
        return switch (store) {
            case "none" -> new NoMetricHistory();
            case "mimir" -> new MimirMetricHistory(url, Duration.ofSeconds(1), timeout, 1_048_576, meters);
            default -> throw new IllegalStateException("nexus.metrics.history.store must be none or mimir");
        };
    }

    /** Its own executor (CLAUDE.md: never rely on Boot's). Full queue = drop and count, never block ingestion. */
    @Bean(name = "metricHistoryExecutor")
    ThreadPoolTaskExecutor metricHistoryExecutor(MeterRegistry meters) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("metric-history-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(1_000);
        executor.setRejectedExecutionHandler((task, pool) ->
                meters.counter("nexus.metrics.history", "operation", "write", "outcome", "dropped").increment());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
