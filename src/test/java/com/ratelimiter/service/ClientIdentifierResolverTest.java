package com.ratelimiter.service;

import com.ratelimiter.config.RateLimiterProperties;
import com.ratelimiter.exception.ClientIdentityException;
import com.ratelimiter.model.ClientIdentityStrategy;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientIdentifierResolverTest {

    @Test
    void resolvesApiKeyFromConfiguredHeader() {
        ClientIdentifierResolver resolver = new ClientIdentifierResolver(properties("X-API-Key", ""));
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("X-API-Key")).thenReturn("client-key");

        assertEquals("client-key", resolver.resolve(request, ClientIdentityStrategy.API_KEY));
    }

    @Test
    void usesAuthenticatedPrincipalInsteadOfUserIdHeader() {
        ClientIdentifierResolver resolver = new ClientIdentifierResolver(properties("X-API-Key", ""));
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("X-User-Id")).thenReturn("untrusted-value");
        when(request.getUserPrincipal()).thenReturn((Principal) () -> "authenticated-user");

        assertEquals("authenticated-user", resolver.resolve(request, ClientIdentityStrategy.USER_ID));
    }

    @Test
    void ignoresForwardedAddressFromUntrustedRemotePeer() {
        ClientIdentifierResolver resolver = new ClientIdentifierResolver(properties("X-API-Key", "10.0.0.2"));
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("10.0.0.9");
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.7");

        assertEquals("10.0.0.9", resolver.resolve(request, ClientIdentityStrategy.IP));
    }

    @Test
    void resolvesClientAddressThroughTrustedProxyChain() {
        ClientIdentifierResolver resolver =
                new ClientIdentifierResolver(properties("X-API-Key", "10.0.0.1,10.0.0.2"));
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("10.0.0.2");
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.7, 10.0.0.1");

        assertEquals("203.0.113.7", resolver.resolve(request, ClientIdentityStrategy.IP));
    }

    @Test
    void failsIfIdentityOrTrustedProxyConfigurationIsInvalid() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        ClientIdentifierResolver resolver = new ClientIdentifierResolver(properties("X-API-Key", ""));

        assertThrows(ClientIdentityException.class,
                () -> resolver.resolve(request, ClientIdentityStrategy.API_KEY));
        assertThrows(IllegalArgumentException.class, () ->
                new ClientIdentifierResolver(properties("X-API-Key", "not-an-ip")));
    }

    private static RateLimiterProperties properties(String apiKeyHeader, String trustedProxies) {
        RateLimiterProperties properties = new RateLimiterProperties();
        properties.getClientIdentity().setApiKeyHeader(apiKeyHeader);
        properties.getClientIdentity().setTrustedProxies(trustedProxies);
        return properties;
    }
}
