/**
 * Automation bounded context (ROADMAP 8.5, ADR-042): project rules of the form
 * trigger -> condition -> action over a CLOSED set of each, run exactly once
 * per (automation, event) by an outbox consumer. Acts through other contexts'
 * application services (incidents), by id.
 */
package com.nexus.api.automation;
