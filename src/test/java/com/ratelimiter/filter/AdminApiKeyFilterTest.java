package com.ratelimiter.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ratelimiter.config.RateLimiterProperties;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminApiKeyFilterTest {

    @Test
    void deniesAdministrativeRequestsWithoutConfiguredToken() throws Exception {
        RateLimiterProperties properties = new RateLimiterProperties();
        AdminApiKeyFilter filter = new AdminApiKeyFilter(properties, new ObjectMapper());
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(adminRequest(), response,
                (request, servletResponse) -> continued.set(true));

        assertFalse(continued.get());
        assertEquals(401, response.getStatus());
        assertFalse(response.getContentAsString().contains("api-token"));
    }

    @Test
    void allowsOnlyTheConfiguredAdminToken() throws Exception {
        RateLimiterProperties properties = new RateLimiterProperties();
        properties.getAdmin().setApiToken("secret-admin-token");
        AdminApiKeyFilter filter = new AdminApiKeyFilter(properties, new ObjectMapper());
        MockHttpServletRequest request = adminRequest();
        request.addHeader("X-Admin-Token", "secret-admin-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> continued.set(true));

        assertTrue(continued.get());
        assertEquals(200, response.getStatus());
    }

    @Test
    void doesNotApplyAdminAuthenticationToBusinessEndpoints() throws Exception {
        RateLimiterProperties properties = new RateLimiterProperties();
        AdminApiKeyFilter filter = new AdminApiKeyFilter(properties, new ObjectMapper());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/search");
        request.setRequestURI("/api/search");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> continued.set(true));

        assertTrue(continued.get());
    }

    private static MockHttpServletRequest adminRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rate-limit/status");
        request.setRequestURI("/rate-limit/status");
        return request;
    }
}
