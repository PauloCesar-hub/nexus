package com.nexus.api.shared.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background jobs (outbox relay, ADR-025). Each job has its own on/off property. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
