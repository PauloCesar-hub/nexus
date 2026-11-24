/**
 * Notification bounded context (ROADMAP 5.4, ADR-029): in-app notifications
 * produced by consuming integration events (through RabbitMQ when enabled,
 * else the outbox relay), read through {@code /me/notifications}.
 */
package com.nexus.api.notification;
