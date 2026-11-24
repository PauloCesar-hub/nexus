package com.nexus.api.identity.application.service;

import org.springframework.test.util.ReflectionTestUtils;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.nexus.api.identity.application.command.LoginCommand;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LoginServiceTest {

    @Mock
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    @Mock
    private LoginThrottle throttle;

    @Mock
    private RefreshTokens refreshTokens;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordHasher passwordHasher;

    @Mock
    private TokenIssuer tokenIssuer;

    @Test
    void issuesTokenOnValidCredentials() {
        User user = User.register(Email.of("paulo@example.com"), "hashed-value", "Paulo");
        when(userRepository.findByEmail(Email.of("paulo@example.com"))).thenReturn(Optional.of(user));
        when(passwordHasher.matches("s3cret123", "hashed-value")).thenReturn(true);
        when(userRepository.lockActiveVersion(user.id(), user.version())).thenReturn(true);
        when(tokenIssuer.issueAccessToken(user))
                .thenReturn(new TokenIssuer.IssuedToken("jwt-token", Instant.now().plusSeconds(3600)));
        when(refreshTokens.startFamily(user.id()))
                .thenReturn(new RefreshTokens.Issued("refresh-token", Instant.now().plusSeconds(86400)));

        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);
        var session = service.handle(new LoginCommand("paulo@example.com", "s3cret123"));

        assertThat(session.accessToken()).isEqualTo("jwt-token");
        assertThat(session.refreshToken()).isEqualTo("refresh-token");
        assertThat(session.userId()).isEqualTo(user.id());
        assertThat(session.toString()).doesNotContain("jwt-token").doesNotContain("refresh-token");
    }

    @Test
    void rejectsSessionWhenAccountChangesAfterPasswordValidation() {
        Email email = Email.of("paulo@example.com");
        User user = User.register(email, "old-hash", "Paulo");
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
        when(passwordHasher.matches("old-password", "old-hash")).thenReturn(true);
        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        assertThatThrownBy(() -> service.handle(new LoginCommand(email.value(), "old-password")))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(userRepository).lockActiveVersion(user.id(), user.version());
        verify(tokenIssuer, never()).issueAccessToken(any());
        verify(refreshTokens, never()).startFamily(any());
    }

    @Test
    void rejectsUnknownEmailWithGenericError() {
        when(userRepository.findByEmail(Email.of("ghost@example.com"))).thenReturn(Optional.empty());

        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        assertThatThrownBy(() -> service.handle(new LoginCommand("ghost@example.com", "whatever")))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void rejectsWrongPasswordWithSameGenericError() {
        User user = User.register(Email.of("paulo@example.com"), "hashed-value", "Paulo");
        when(userRepository.findByEmail(Email.of("paulo@example.com"))).thenReturn(Optional.of(user));
        when(passwordHasher.matches("wrong-password", "hashed-value")).thenReturn(false);

        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        assertThatThrownBy(() -> service.handle(new LoginCommand("paulo@example.com", "wrong-password")))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void rejectsMalformedEmailWithSameGenericErrorInsteadOfLeakingValidationDetail() {
        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        assertThatThrownBy(() -> service.handle(new LoginCommand("not-an-email", "whatever")))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    // --- ROADMAP 1.4: every path does exactly ONE password-hash comparison, so
    // response time cannot tell "no such user" from "wrong password".

    @Test
    void unknownEmailStillPaysForOneHashComparison() {
        when(userRepository.findByEmail(Email.of("ghost@example.com"))).thenReturn(Optional.empty());
        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        assertThatThrownBy(() -> service.handle(new LoginCommand("ghost@example.com", "whatever")))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(passwordHasher, times(1)).matches(eq("whatever"), any());
    }

    @Test
    void malformedEmailStillPaysForOneHashComparison() {
        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        assertThatThrownBy(() -> service.handle(new LoginCommand("not-an-email", "whatever")))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(passwordHasher, times(1)).matches(eq("whatever"), any());
    }

    @Test
    void inactiveUserIsRejectedEvenWithTheRightPasswordAndStillPaysForOneComparison() {
        User user = User.register(Email.of("gone@example.com"), "hashed-value", "Gone");
        ReflectionTestUtils.setField(user, "active", false);
        when(userRepository.findByEmail(Email.of("gone@example.com"))).thenReturn(Optional.of(user));
        when(passwordHasher.matches("right-password", "hashed-value")).thenReturn(true);
        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        assertThatThrownBy(() -> service.handle(new LoginCommand("gone@example.com", "right-password")))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(passwordHasher, times(1)).matches(eq("right-password"), any());
        verify(tokenIssuer, never()).issueAccessToken(any());
        verify(refreshTokens, never()).startFamily(any());   // failed logins write nothing (ADR-020)
    }

    @Test
    void dummyHashIsProducedByTheRealHasherSoItTracksTheConfiguredCost() {
        new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        // Built once at construction through the port, never hard-coded: if the
        // BCrypt cost is raised, the dummy comparison gets equally slower.
        verify(passwordHasher, times(1)).hash(any());
    }

    // --- ROADMAP 1.5: BCrypt only reads 72 bytes, so "password + anything" used to log in.

    @Test
    void passwordLongerThanBcryptReadsIsRejectedEvenIfTheHasherSaysItMatches() {
        String registered = "a".repeat(72);
        User user = User.register(Email.of("long@example.com"), "hash-of-72", "Long");
        when(userRepository.findByEmail(Email.of("long@example.com"))).thenReturn(Optional.of(user));
        when(passwordHasher.matches(any(), any())).thenReturn(true); // simulate BCrypt truncation
        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        assertThatThrownBy(() -> service.handle(new LoginCommand("long@example.com", registered + "anything")))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(passwordHasher, times(1)).matches(any(), any());   // timing stays uniform (1.4)
        verify(passwordHasher, never()).matches(any(), eq("hash-of-72")); // never against the real hash
        verify(tokenIssuer, never()).issueAccessToken(any());
        verify(refreshTokens, never()).startFamily(any());   // failed logins write nothing (ADR-020)
    }

    @Test
    void loginComparesTheNfcFormSoAccentsFromAnotherKeyboardMatch() {
        User user = User.register(Email.of("cafe@example.com"), "hashed", "Cafe");
        when(userRepository.findByEmail(Email.of("cafe@example.com"))).thenReturn(Optional.of(user));
        when(passwordHasher.matches("caf\u00e9-senha", "hashed")).thenReturn(true);
        when(userRepository.lockActiveVersion(user.id(), user.version())).thenReturn(true);
        when(tokenIssuer.issueAccessToken(user)).thenReturn(new TokenIssuer.IssuedToken("t", Instant.now()));
        when(refreshTokens.startFamily(user.id())).thenReturn(new RefreshTokens.Issued("r", Instant.now()));
        var service = new LoginService(userRepository, passwordHasher, tokenIssuer, refreshTokens, throttle, eventPublisher);

        var session = service.handle(new LoginCommand("cafe@example.com", "cafe\u0301-senha"));

        assertThat(session.accessToken()).isEqualTo("t");
    }
}

