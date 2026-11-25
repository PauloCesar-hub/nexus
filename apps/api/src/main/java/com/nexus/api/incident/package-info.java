/**
 * Incident bounded context (ROADMAP 8.3, ADR-040): incidents with INCIDENT-n
 * keys, their state machine and timeline, and the alert rules that open them
 * from metric samples. Reaches projects through {@code ProjectAccessService}
 * and environments through {@code EnvironmentService}, by id.
 */
package com.nexus.api.incident;
