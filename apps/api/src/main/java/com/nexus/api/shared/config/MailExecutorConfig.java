package com.nexus.api.shared.config;

import java.util.concurrent.Executor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Dedicated executor for after-commit mail (ADR-019). It used to be Boot's
 * {@code applicationTaskExecutor}, which Boot only creates when NO other
 * {@link Executor} bean exists - the STOMP broker (ADR-031) registers its own
 * channel executors, and the mail executor silently vanished at startup.
 * Small and bounded: mail is best-effort; when the queue is full the caller
 * runs the send (back-pressure) instead of piling up unbounded work.
 */
@Configuration
public class MailExecutorConfig {

    @Bean(name = "mailExecutor")
    public ThreadPoolTaskExecutor mailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("mail-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(500);
        executor.setRejectedExecutionHandler(new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }
}
