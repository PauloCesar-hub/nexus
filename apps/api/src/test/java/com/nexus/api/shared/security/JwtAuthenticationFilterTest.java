package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.identity.application.service.InvalidTokenException;
import com.nexus.api.identity.application.service.TokenValidator;
import jakarta.servlet.FilterChain;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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
    void withoutAuthorizationHeaderContinuesAsAnonymous() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Boolean> principalDuringChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> principalDuringChain.set(CurrentPrincipalHolder.get().isPresent());

        filter.doFilter(request, response, chain);

        assertThat(principalDuringChain.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(200); // untouched - filter didn't reject anything
        assertThat(CurrentPrincipalHolder.get()).isEmpty(); // cleared after the chain
        verifyNoInteractions(tokenValidator);
    }

    @Test
    void withValidBearerTokenPopulatesPrincipalDuringTheChainThenClearsIt() throws Exception {
        AuthenticatedPrincipal principal = new AuthenticatedPrincipal(UUID.randomUUID(), "a@b.com", "A");
        when(tokenValidator.validate("good-token")).thenReturn(principal);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer good-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<AuthenticatedPrincipal> seenDuringChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> seenDuringChain.set(CurrentPrincipalHolder.get().orElse(null));

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain.get()).isEqualTo(principal);
        assertThat(CurrentPrincipalHolder.get()).isEmpty(); // cleared after the chain
    }

    @Test
    void withInvalidTokenRejectsImmediatelyAndNeverCallsTheChain() throws Exception {
        when(tokenValidator.validate("bad-token")).thenThrow(new InvalidTokenException(new RuntimeException("boom")));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer bad-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("invalid_token");
        verify(chain, org.mockito.Mockito.never()).doFilter(request, response);
        assertThat(CurrentPrincipalHolder.get()).isEmpty();
    }
}
