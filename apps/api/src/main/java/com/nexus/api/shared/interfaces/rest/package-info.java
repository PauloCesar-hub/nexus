/**
 * REST-layer concerns that apply across every bounded context - currently
 * just the global exception handler for cross-cutting exceptions
 * (authentication, and an unhandled-exception fallback). Module-specific
 * exception handling stays in that module's own
 * {@code <context>.interfaces.rest} package.
 */
package com.nexus.api.shared.interfaces.rest;
