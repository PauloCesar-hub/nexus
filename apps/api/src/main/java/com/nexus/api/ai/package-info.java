/**
 * AI bounded context (ROADMAP Phase 10, ADR-049). 10.1: a provider-neutral chat
 * port ({@code ChatModel}) and its first adapter (Ollama, local). The model never
 * touches the database: it only ever sees what tools (10.2) return, under the
 * end user's identity. Prompts and completions are tenant data - never logged.
 */
package com.nexus.api.ai;
