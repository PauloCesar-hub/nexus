package com.nexus.api.identity.interfaces.rest;

import com.nexus.api.identity.application.command.LoginCommand;
import com.nexus.api.identity.application.command.RegisterUserCommand;
import com.nexus.api.identity.application.service.LoginService;
import com.nexus.api.identity.application.service.RegisterUserService;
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
    private final LoginService loginService;

    public AuthController(RegisterUserService registerUserService, LoginService loginService) {
        this.registerUserService = registerUserService;
        this.loginService = loginService;
    }

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        var result = registerUserService.handle(
                new RegisterUserCommand(request.email(), request.password(), request.displayName()));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new RegisterResponse(result.id(), result.email(), result.displayName()));
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        var session = loginService.handle(new LoginCommand(request.email(), request.password()));

        long expiresInSeconds = Duration.between(Instant.now(), session.expiresAt()).getSeconds();

        return ResponseEntity.ok(new LoginResponse(session.accessToken(), "Bearer", Math.max(expiresInSeconds, 0)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<Void> refresh() {
        // Deferred on purpose: refresh token issuance + rotation + reuse
        // detection (project brief, section 9) is a distinct, non-trivial
        // piece of design work (needs its own persistence for revocation)
        // and shouldn't be faked with a shortcut here.
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        // Deferred alongside /refresh - logout only means something once
        // there's a revocation mechanism (refresh token invalidation) to
        // actually act on.
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
    }
}
