package com.ratelimiter.service;

import com.ratelimiter.config.RateLimiterProperties;
import com.ratelimiter.model.RateLimitRule;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EndpointRuleResolverTest {

    @Test
    void selectsNormalizedEndpointRuleAndFallsBackToDefault() {
        RateLimiterProperties properties = new RateLimiterProperties();
        RateLimiterProperties.Rule ordersRule = new RateLimiterProperties.Rule();
        ordersRule.setCapacity(5);
        ordersRule.setRefillTokensPerSecond(1);
        properties.setEndpointRules(Map.of("POST /api/orders", ordersRule));
        EndpointRuleResolver resolver = new EndpointRuleResolver(properties);

        assertEquals(new RateLimitRule(5, 1), resolver.resolve("post", "/api/orders/"));
        assertEquals(new RateLimitRule(100, 10), resolver.resolve("GET", "/other"));
    }

    @Test
    void rejectsMalformedEndpointRule() {
        RateLimiterProperties properties = new RateLimiterProperties();
        properties.setEndpointRules(Map.of("api/orders", new RateLimiterProperties.Rule()));

        assertThrows(IllegalArgumentException.class, () -> new EndpointRuleResolver(properties));
    }
}
