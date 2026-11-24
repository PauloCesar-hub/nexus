/**
 * Audit trail bounded context (ROADMAP Phase 4, ADR-024): an append-only record
 * of who did what, in which organization. Written in the business transaction
 * from integration events; read through a tenant-scoped API.
 */
package com.nexus.api.audit;
