package com.nexus.api.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.jsonwebtoken.Jwts;
import java.security.KeyPair;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

/** ADR-021: with no provider configured (the default), RS256 tokens are simply rejected. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class OidcDisabledIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void externalTokensAreRejectedWhenNoProviderIsConfigured() throws Exception {
        KeyPair key = Jwts.SIG.RS256.keyPair().build();
        Instant now = Instant.now();
        String token = Jwts.builder().header().keyId("k1").and().issuer("https://idp.test").audience().add("nexus-api")
                .and().subject("someone").claim("email", "x@example.com").claim("email_verified", true)
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(300)))
                .signWith(key.getPrivate(), Jwts.SIG.RS256).compact();

        mockMvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }
}
