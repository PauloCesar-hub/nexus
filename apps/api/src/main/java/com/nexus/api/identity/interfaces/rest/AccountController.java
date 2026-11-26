package com.nexus.api.identity.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.identity.application.service.AccountSecurityService;
import com.nexus.api.identity.application.service.EmailVerificationService;
import com.nexus.api.identity.application.service.PasswordResetService;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Account lifecycle (ROADMAP 2.8, ADR-019). The three {@code /auth/...}
 * routes are PUBLIC (listed in {@code PublicEndpoints}): they are reached from
 * an e-mail link or by someone who cannot log in. The {@code /me/...} routes
 * are authenticated and also require the current password where it matters.
 */
@RestController
public class AccountController {

    private final EmailVerificationService emailVerification;
    private final PasswordResetService passwordReset;
    private final AccountSecurityService accountSecurity;

    public AccountController(EmailVerificationService emailVerification, PasswordResetService passwordReset,
                             AccountSecurityService accountSecurity) {
        this.emailVerification = emailVerification;
        this.passwordReset = passwordReset;
        this.accountSecurity = accountSecurity;
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @PostMapping("/auth/verify-email")
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
        emailVerification.verify(request.token());
        return ResponseEntity.noContent().build();
    }

    /** Always 202, whatever the address: no account enumeration (ADR-019). */
    @PostMapping("/auth/password/forgot")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordReset.requestReset(request.email());
        return ResponseEntity.accepted().build();
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @PostMapping("/auth/password/reset")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordReset.reset(request.token(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/me/verify-email/resend")
    public ResponseEntity<Void> resendVerification() {
        AuthenticatedPrincipal principal = CurrentPrincipalHolder.require();
        emailVerification.resend(principal.userId());
        return ResponseEntity.accepted().build();
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @PostMapping("/me/password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        AuthenticatedPrincipal principal = CurrentPrincipalHolder.require();
        accountSecurity.changePassword(principal.userId(), request.currentPassword(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @PostMapping("/me/deactivate")
    public ResponseEntity<Void> deactivate(@Valid @RequestBody DeactivateAccountRequest request) {
        AuthenticatedPrincipal principal = CurrentPrincipalHolder.require();
        accountSecurity.deactivate(principal.userId(), request.currentPassword());
        return ResponseEntity.noContent().build();
    }
}
