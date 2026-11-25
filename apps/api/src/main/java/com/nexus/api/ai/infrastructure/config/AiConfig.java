package com.nexus.api.ai.infrastructure.config;

import com.nexus.api.ai.application.service.ChatModel;
import com.nexus.api.ai.infrastructure.ollama.OllamaChatModel;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code nexus.ai.provider} (ADR-049): {@code none} (default - AI off) or {@code ollama}
 * (local). A cloud provider sends tenant data off the infrastructure: it needs its own
 * ADR and explicit opt-in, and is not wired here on purpose.
 */
@Configuration(proxyBeanMethods = false)
public class AiConfig {

    @Bean
    ChatModel chatModel(@Value("${nexus.ai.provider:none}") String provider,
                        @Value("${nexus.ai.ollama.base-url:http://localhost:11434}") URI baseUrl,
                        @Value("${nexus.ai.ollama.model:qwen2.5:0.5b}") String model,
                        @Value("${nexus.ai.ollama.connect-timeout:2s}") Duration connectTimeout,
                        @Value("${nexus.ai.ollama.request-timeout:60s}") Duration requestTimeout,
                        @Value("${nexus.ai.ollama.max-response-bytes:1048576}") int maxResponseBytes,
                        MeterRegistry meters) {
        return switch (provider) {
            case "none" -> new DisabledChatModel();
            case "ollama" -> new MeteredChatModel(new OllamaChatModel(baseUrl, model, connectTimeout, requestTimeout,
                    maxResponseBytes), model, meters);
            default -> throw new IllegalStateException("nexus.ai.provider must be none or ollama");
        };
    }
}
