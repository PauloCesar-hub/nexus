package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.command.RegisterUserCommand;
import com.nexus.api.identity.application.event.UserRegistered;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.identity.domain.valueobject.PlainPassword;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers a new user. See {@code identity.application.event.UserRegistered}
 * for why the event is published in-process here rather than collected on
 * the aggregate.
 */
@Service
public class RegisterUserService {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final ApplicationEventPublisher eventPublisher;
    private final EmailVerificationService emailVerification;

    public RegisterUserService(
            UserRepository userRepository,
            PasswordHasher passwordHasher,
            ApplicationEventPublisher eventPublisher,
            EmailVerificationService emailVerification) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.eventPublisher = eventPublisher;
        this.emailVerification = emailVerification;
    }

    @Transactional
    public RegisteredUser handle(RegisterUserCommand command) {
        Email email = Email.of(command.email());
        // Checked before the email lookup: an unacceptable password gets the
        // same 400 whether or not the email is taken.
        PlainPassword password = PlainPassword.forRegistration(command.rawPassword());

        if (userRepository.existsByEmail(email)) {
            throw new EmailAlreadyInUseException(email.value());
        }

        String hashed = passwordHasher.hash(password.value());
        User user = User.register(email, hashed, command.displayName());
        User saved = userRepository.save(user);
        emailVerification.start(saved);   // e-mail leaves only if this transaction commits (ADR-019)

        eventPublisher.publishEvent(
                new UserRegistered(saved.id(), saved.email().value(), Instant.now()));

        return new RegisteredUser(saved.id(), saved.email().value(), saved.displayName());
    }

    public record RegisteredUser(UUID id, String email, String displayName) {
    }
}
