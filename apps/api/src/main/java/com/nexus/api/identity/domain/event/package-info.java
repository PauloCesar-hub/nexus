/**
 * Domain events raised by Identity aggregates (UserRegistered, ...). Consumed
 in-process for now (ADR-001); becomes the seam for RabbitMQ once the
 event-driven phase starts (project brief, section 13).
 */
package com.nexus.api.identity.domain.event;
