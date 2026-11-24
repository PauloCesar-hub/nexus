package com.nexus.api.identity.application.service;

import java.util.UUID;

/**
 * Port: may this user's account be deactivated? Defined here, implemented by
 * the organization context (dependency inversion - identity must not depend
 * on organization, which already depends on identity's {@code UserDirectory}).
 *
 * <p>Called inside the deactivation transaction; an implementation that needs
 * locks takes them there and they are held until commit (ADR-013). Returns a
 * boolean, never throws for "blocked": see CLAUDE.md on exceptions crossing
 * {@code @Transactional} beans.
 */
public interface AccountDeactivationGuard {

    boolean blocksDeactivation(UUID userId);
}
