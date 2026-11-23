package com.nexus.api.shared.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.identity.application.service.InvalidTokenException;
import com.nexus.api.identity.application.service.TokenValidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs once per request. If an {@code Authorization: Bearer <token>} header
 * is present, validates it and populates {@code CurrentPrincipalHolder} for
 * the rest of the request. Always clears the holder afterwards, even on
 * exception, so a pooled thread never carries a principal into the next
 * request.
 *
 * <p>Behavior on a bad token is deliberately "fail closed, immediately":
 * a syntactically-present-but-invalid/expired token gets a {@code 401}
 * from this filter directly (Spring MVC's exception advice never sees it -
 * that machinery only runs after {@code DispatcherServlet}, downstream of
 * this filter). A request with NO {@code Authorization} header at all is
 * treated as anonymous and allowed to continue - whether that's acceptable
 * is up to the endpoint: call {@code CurrentPrincipalHolder.require()} to
 * demand a principal (see {@code MeController}), or don't, for a public
 * endpoint like {@code /auth/register}.
 *
 * <p>Not yet doing: tenant resolution. Per project brief section 10, that's
 * the next stage of the pipeline (Authentication → Identity → Tenant →
 * Authorization → Resource) and belongs to the Organization bounded
 * context, once it exists.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final TokenValidator tokenValidator;
    private final ObjectMapper objectMapper;

    public JwtAuthenticationFilter(TokenValidator tokenValidator, ObjectMapper objectMapper) {
        this.tokenValidator = tokenValidator;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String header = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (header != null && header.startsWith(BEARER_PREFIX)) {
            String rawToken = header.substring(BEARER_PREFIX.length()).trim();
            try {
                CurrentPrincipalHolder.set(tokenValidator.validate(rawToken));
            } catch (InvalidTokenException invalid) {
                writeUnauthorized(response);
                return; // reject here - do not let an invalid token reach any controller
            }
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            CurrentPrincipalHolder.clear();
        }
    }

    private void writeUnauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", HttpStatus.UNAUTHORIZED.value());
        body.put("error", "invalid_token");
        body.put("message", "The provided access token is invalid or expired.");

        objectMapper.writeValue(response.getWriter(), body);
    }
}
