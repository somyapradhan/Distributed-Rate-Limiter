package com.ratelimiter.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ratelimiter.config.RateLimiterProperties;
import com.ratelimiter.model.ClientIdentityStrategy;
import com.ratelimiter.model.TokenBucketDecision;
import com.ratelimiter.service.EndpointRuleResolver;
import com.ratelimiter.service.RateLimiterMetrics;
import com.ratelimiter.service.RateLimiterService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RateLimitFilterTest {

    private final RateLimiterService rateLimiterService = mock(RateLimiterService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RateLimiterMetrics metrics = new RateLimiterMetrics(new SimpleMeterRegistry());
    private RateLimiterProperties properties;
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        properties = new RateLimiterProperties();
        filter = new RateLimitFilter(
                rateLimiterService,
                new EndpointRuleResolver(properties),
                properties,
                objectMapper,
                metrics);
    }

    @Test
    void addsLimitHeadersAndContinuesAllowedRequest() throws Exception {
        when(rateLimiterService.check(any(), eq(ClientIdentityStrategy.API_KEY), any()))
                .thenReturn(new TokenBucketDecision(true, 4, 1_000, 0, 2_000));
        MockHttpServletRequest request = request("/api/orders");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> continued.set(true));

        assertTrue(continued.get());
        assertEquals("100", response.getHeader("X-RateLimit-Limit"));
        assertEquals("4", response.getHeader("X-RateLimit-Remaining"));
        assertEquals("2", response.getHeader("X-RateLimit-Reset"));
        assertEquals(200, response.getStatus());
    }

    @Test
    void returnsStructured429WithoutContinuingRejectedRequest() throws Exception {
        when(rateLimiterService.check(any(), eq(ClientIdentityStrategy.API_KEY), any()))
                .thenReturn(new TokenBucketDecision(false, 0, 1_000, 1_200, 5_000));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request("/api/orders"), response,
                (servletRequest, servletResponse) -> continued.set(true));

        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertFalse(continued.get());
        assertEquals(429, response.getStatus());
        assertEquals("2", response.getHeader("Retry-After"));
        assertEquals("Too Many Requests", body.get("error").asText());
        assertEquals(2, body.get("retryAfter").asLong());
        assertEquals(5, body.get("resetTime").asLong());
    }

    @Test
    void failsClosedWith503WhenRedisIsUnavailable() throws Exception {
        when(rateLimiterService.check(any(), any(), any()))
                .thenThrow(new RedisConnectionFailureException("redis details"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request("/api/orders"), response,
                (servletRequest, servletResponse) -> continued.set(true));

        assertFalse(continued.get());
        assertEquals(503, response.getStatus());
        assertFalse(response.getContentAsString().contains("redis details"));
    }

    @Test
    void failsOpenOnlyWhenConfigured() throws Exception {
        properties.setRedisFailurePolicy(RateLimiterProperties.RedisFailurePolicy.FAIL_OPEN);
        filter = new RateLimitFilter(
                rateLimiterService,
                new EndpointRuleResolver(properties),
                properties,
                objectMapper,
                metrics);
        when(rateLimiterService.check(any(), any(), any()))
                .thenThrow(new RedisConnectionFailureException("redis details"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request("/api/orders"), response,
                (servletRequest, servletResponse) -> continued.set(true));

        assertTrue(continued.get());
        assertEquals(200, response.getStatus());
    }

    @Test
    void bypassesActuatorRequests() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request("/actuator/health"), response,
                (servletRequest, servletResponse) -> continued.set(true));

        assertTrue(continued.get());
        verify(rateLimiterService, org.mockito.Mockito.never()).check(any(), any(), any());
    }

    private static MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setRequestURI(path);
        return request;
    }
}
