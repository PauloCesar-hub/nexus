package com.nexus.api.identity.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexus.api.identity.application.command.RegisterUserCommand;
import com.nexus.api.identity.application.event.UserRegistered;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.shared.domain.DomainValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class RegisterUserServiceTest {

    @Mock
    private EmailVerificationService emailVerification;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordHasher passwordHasher;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Test
    void registersNewUserWhenEmailNotTaken() {
        when(userRepository.existsByEmail(Email.of("paulo@example.com"))).thenReturn(false);
        when(passwordHasher.hash("s3cret123")).thenReturn("hashed-value");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var service = new RegisterUserService(userRepository, passwordHasher, eventPublisher, emailVerification);

        var result = service.handle(new RegisterUserCommand("paulo@example.com", "s3cret123", "Paulo"));

        assertThat(result.email()).isEqualTo("paulo@example.com");
        assertThat(result.displayName()).isEqualTo("Paulo");
        verify(eventPublisher).publishEvent(any(UserRegistered.class));
        verify(emailVerification).start(any(User.class));   // ADR-019: every new account gets a link
    }

    @Test
    void rejectsRegistrationWhenEmailAlreadyInUse() {
        when(userRepository.existsByEmail(Email.of("paulo@example.com"))).thenReturn(true);

        var service = new RegisterUserService(userRepository, passwordHasher, eventPublisher, emailVerification);

        assertThatThrownBy(() ->
                        service.handle(new RegisterUserCommand("paulo@example.com", "s3cret123", "Paulo")))
                .isInstanceOf(EmailAlreadyInUseException.class);
    }

    @Test
    void rejectsMalformedEmailBeforeTouchingRepository() {
        var service = new RegisterUserService(userRepository, passwordHasher, eventPublisher, emailVerification);

        assertThatThrownBy(() -> service.handle(new RegisterUserCommand("not-an-email", "s3cret123", "Paulo")))
                .isInstanceOf(DomainValidationException.class);
    }
}
