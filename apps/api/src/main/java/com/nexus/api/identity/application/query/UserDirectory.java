package com.nexus.api.identity.application.query;

import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The identity context's published account API for OTHER contexts (architecture
 * rule R6: cross-context calls go through the application layer). Exposes
 * summaries, never the {@code User} aggregate.
 */
@Service
public class UserDirectory {

    private final UserRepository userRepository;

    public UserDirectory(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /** @throws com.nexus.api.shared.domain.DomainValidationException if the email is malformed */
    @Transactional(readOnly = true)
    public Optional<UUID> findActiveUserIdByEmail(String rawEmail) {
        return userRepository.findByEmail(Email.of(rawEmail)).filter(User::isActive).map(User::id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActiveUser(UUID userId) {
        return userRepository.lockActive(userId);
    }

    @Transactional(readOnly = true)
    public boolean isActive(UUID userId) {
        return userRepository.isActive(userId);
    }

    /** One query for any number of ids - callers listing users must not loop (N+1). */
    @Transactional(readOnly = true)
    public Map<UUID, UserSummary> summariesOf(Collection<UUID> ids) {
        return userRepository.findAllById(ids).stream()
                .map(u -> new UserSummary(u.id(), u.email().value(), u.displayName()))
                .collect(Collectors.toMap(UserSummary::id, Function.identity()));
    }
}
