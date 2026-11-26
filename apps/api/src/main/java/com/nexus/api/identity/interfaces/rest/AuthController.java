package com.nexus.api.identity.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.identity.application.command.LoginCommand;
import com.nexus.api.identity.application.command.RegisterUserCommand;
import com.nexus.api.identity.application.service.InvalidRefreshTokenException;
import com.nexus.api.identity.application.service.LoginService.AuthenticatedSession;
import com.nexus.api.identity.application.service.RegisterUserService;
import com.nexus.api.identity.application.service.SessionService;
import com.nexus.api.identity.application.service.ThrottledLogin;
import jakarta.validation.Valid;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Identity auth flow (project brief, section 9). Controllers stay thin -
 * they translate DTOs to commands, call an application service, and map
 * the result back. No business rules live here.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final RegisterUserService registerUserService;
    private final ThrottledLogin loginService;
    private final SessionService sessionService;

    public AuthController(RegisterUserService registerUserService, ThrottledLogin loginService,
                          SessionService sessionService) {
        this.registerUserService = registerUserService;
        this.loginService = loginService;
        this.sessionService = sessionService;
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        var result = registerUserService.handle(
                new RegisterUserCommand(request.email(), request.password(), request.displayName()));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new RegisterResponse(result.id(), result.email(), result.displayName()));
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(toResponse(loginService.handle(new LoginCommand(request.email(), request.password()))));
    }

    /**
     * Public (ADR-020): rotates the refresh token. The old one is dead from now
     * on; presenting it again revokes the whole session. Clients must not run
     * two refreshes with the same token in parallel (single-flight).
     */
    @PostMapping("/refresh")
    public ResponseEntity<LoginResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        AuthenticatedSession session = sessionService.refresh(request.refreshToken())
                .orElseThrow(InvalidRefreshTokenException::new);   // thrown after commit: revocations are kept
        return ResponseEntity.ok(toResponse(session));
    }

    /** Public, idempotent, always 204: ends the session the refresh token belongs to (ADR-020). */
    @ApiResponse(responseCode = "204", description = "No Content")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest request) {
        sessionService.logout(request.refreshToken());
        return ResponseEntity.noContent().build();
    }

    private static LoginResponse toResponse(AuthenticatedSession session) {
        Instant now = Instant.now();
        return new LoginResponse(session.accessToken(), "Bearer", secondsUntil(now, session.expiresAt()),
                session.refreshToken(), secondsUntil(now, session.refreshExpiresAt()));
    }

    private static long secondsUntil(Instant now, Instant then) {
        return Math.max(Duration.between(now, then).getSeconds(), 0);
    }
}
