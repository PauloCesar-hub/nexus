package com.nexus.api.identity.infrastructure.security;

import com.nexus.api.identity.application.service.ExternalSignIn;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.InvalidTokenException;
import com.nexus.api.shared.security.TokenValidator;
import io.jsonwebtoken.JwtException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * THE {@link TokenValidator} (ADR-021): routes by the token's {@code alg}.
 * HS256 -> Nexus' own tokens ({@link JwtTokenValidator}); RS256/ES256 -> the
 * external OIDC provider, if one is configured. Anything else is rejected.
 *
 * <p>Reading {@code alg} from an unverified header is safe here because each
 * branch then PINS its algorithm and key type: an RS256 token never reaches
 * the HMAC validator, and the OIDC branch only uses public keys - the classic
 * "RS256 token re-signed as HS256 with the public key" confusion cannot work.
 */
@Primary
@Component
public class DelegatingTokenValidator implements TokenValidator {

    private static final Logger log = LoggerFactory.getLogger(DelegatingTokenValidator.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JwtTokenValidator ownTokens;
    private final OidcTokenValidator externalTokens;   // null when no provider is configured
    private final ExternalSignIn externalSignIn;
    private final UserRepository users;

    public DelegatingTokenValidator(JwtTokenValidator ownTokens, OidcProperties oidc, ExternalSignIn externalSignIn,
                                    UserRepository users) {
        this.ownTokens = ownTokens;
        this.externalTokens = oidc.enabled() ? new OidcTokenValidator(oidc) : null;
        this.externalSignIn = externalSignIn;
        this.users = users;
    }

    @Override
    public AuthenticatedPrincipal validate(String rawToken) {
        String alg = algorithmOf(rawToken);
        if ("HS256".equals(alg)) {
            AuthenticatedPrincipal principal = ownTokens.validate(rawToken);
            if (!users.isActive(principal.userId())) {
                throw new InvalidTokenException(null);
            }
            return principal;
        }
        if (externalTokens != null && ("RS256".equals(alg) || "ES256".equals(alg))) {
            try {
                return externalSignIn.resolve(externalTokens.verify(rawToken))
                        .map(AuthenticatedPrincipal::new)
                        .orElseThrow(() -> new InvalidTokenException(null));
            } catch (JwtException | IllegalArgumentException untrusted) {
                log.debug("external token rejected: {}: {}", untrusted.getClass().getSimpleName(), untrusted.getMessage());
                throw new InvalidTokenException(untrusted);
            }
        }
        throw new InvalidTokenException(null);
    }

    private static String algorithmOf(String rawToken) {
        int dot = rawToken == null ? -1 : rawToken.indexOf('.');
        if (dot <= 0) {
            throw new InvalidTokenException(null);
        }
        try {
            JsonNode header = JSON.readTree(new String(
                    Base64.getUrlDecoder().decode(rawToken.substring(0, dot)), StandardCharsets.UTF_8));
            JsonNode alg = header.get("alg");
            return alg != null && alg.isString() ? alg.asString() : "";
        } catch (RuntimeException malformed) {
            throw new InvalidTokenException(malformed);
        }
    }
}
