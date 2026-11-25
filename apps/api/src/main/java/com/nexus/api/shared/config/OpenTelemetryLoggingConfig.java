package com.nexus.api.shared.config;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Connects the Logback {@code OTEL} appender (logback-spring.xml) to Boot's
 * OpenTelemetry SDK (ROADMAP 9.2, ADR-045). Boot configures the SDK and, with
 * {@code management.opentelemetry.logging.export.otlp.endpoint} set (the
 * {@code otel} profile), an OTLP log exporter; this only installs the bridge.
 * Records logged before installation are dropped by the appender - startup
 * logs still reach the console.
 */
@Configuration(proxyBeanMethods = false)
public class OpenTelemetryLoggingConfig {

    @Bean
    InitializingBean openTelemetryAppenderInstaller(OpenTelemetry openTelemetry) {
        return () -> OpenTelemetryAppender.install(openTelemetry);
    }
}
