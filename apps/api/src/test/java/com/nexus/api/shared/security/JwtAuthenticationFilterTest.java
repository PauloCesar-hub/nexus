package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class JwtAuthenticationFilterTest {

    private final TokenValidator tokenValidator = mock(TokenValidator.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(tokenValidator, new ObjectMapper());

    @AfterEach
    void cleanup() {
        CurrentPrincipalHolder.clear();
    }

    @Test
    void publicEndpointWithoutTokenContinuesAsAnonymous() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Boolean> principalDuringChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> principalDuringChain.set(CurrentPrincipalHolder.get().isPresent());

        filter.doFilter(request, response, chain);

        assertThat(principalDuringChain.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(200); // untouched - filter didn't reject anything
        assertThat(CurrentPrincipalHolder.get()).isEmpty();
        verifyNoInteractions(tokenValidator);
    }

    /**
     * The defect ROADMAP 1.1 fixes: before ADR-005 this request reached the
     * controller, and only the controller's own require() call stood between
     * an anonymous caller and the resource.
     */
    @Test
    void protectedEndpointWithoutTokenIsRejectedBeforeAnyController() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/some/endpoint/that/forgot/require");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"error\":\"unauthenticated\"");
        verify(chain, never()).doFilter(request, response);
        verifyNoInteractions(tokenValidator);
    }

    @Test
    void nonBearerAuthorizationHeaderIsTreatedAsNoToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/me");
        request.addHeader("Authorization", "Basic dXNlcjpwYXNz");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void withValidBearerTokenPopulatesPrincipalDuringTheChainThenClearsIt() throws Exception {
        AuthenticatedPrincipal principal = new AuthenticatedPrincipal(UUID.randomUUID());
        when(tokenValidator.validate("good-token")).thenReturn(principal);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/me");
        request.addHeader("Authorization", "Bearer good-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<AuthenticatedPrincipal> seenDuringChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> seenDuringChain.set(CurrentPrincipalHolder.get().orElse(null));

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain.get()).isEqualTo(principal);
        assertThat(CurrentPrincipalHolder.get()).isEmpty(); // cleared after the chain
    }

    @Test
    void principalIsClearedEvenWhenTheChainThrows() throws Exception {
        when(tokenValidator.validate("good-token"))
                .thenReturn(new AuthenticatedPrincipal(UUID.randomUUID()));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/me");
        request.addHeader("Authorization", "Bearer good-token");
        FilterChain chain = (req, res) -> {
            throw new IllegalStateException("controller blew up");
        };

        try {
            filter.doFilter(request, new MockHttpServletResponse(), chain);
        } catch (IllegalStateException expected) {
            // propagated as before
        }

        assertThat(CurrentPrincipalHolder.get()).isEmpty();
    }

    @Test
    void withInvalidTokenRejectsImmediatelyAndNeverCallsTheChain() throws Exception {
        when(tokenValidator.validate("bad-token")).thenThrow(new InvalidTokenException(new RuntimeException("boom")));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/me");
        request.addHeader("Authorization", "Bearer bad-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("invalid_token");
        verify(chain, never()).doFilter(request, response);
        assertThat(CurrentPrincipalHolder.get()).isEmpty();
    }

    @Test
    void databaseFailureDuringAuthenticationReturnsServiceUnavailable() throws Exception {
        when(tokenValidator.validate("good-token")).thenThrow(new DataAccessResourceFailureException("private detail"));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/me");
        request.addHeader("Authorization", "Bearer good-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("database_unavailable").doesNotContain("private detail");
        verifyNoInteractions(chain);
    }

    @Test
    void invalidTokenIsRejectedEvenOnAPublicEndpoint() throws Exception {
        when(tokenValidator.validate("bad-token")).thenThrow(new InvalidTokenException(new RuntimeException("boom")));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login");
        request.addHeader("Authorization", "Bearer bad-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, mock(FilterChain.class));

        assertThat(response.getStatus()).isEqualTo(401); // fail closed: never silently downgrade to anonymous
    }

    @Test
    void nonCanonicalPathIsRejectedBeforeTokenOrAllowlistAreConsulted() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login/../../me");
        request.addHeader("Authorization", "Bearer whatever");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("malformed_request");
        verify(chain, never()).doFilter(request, response);
        verifyNoInteractions(tokenValidator);
    }
}
