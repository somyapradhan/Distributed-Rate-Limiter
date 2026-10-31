package com.ratelimiter.service;

import com.ratelimiter.config.RateLimiterProperties;
import com.ratelimiter.model.RateLimitRule;
import com.ratelimiter.util.EndpointPathNormalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class EndpointRuleResolver {

    private final RateLimitRule defaultRule;
    private final Map<String, RateLimitRule> endpointRules;

    public EndpointRuleResolver(RateLimiterProperties properties) {
        this.defaultRule = toRateLimitRule(properties.getDefaultRule());
        this.endpointRules = new HashMap<>();
        properties.getEndpointRules().forEach((endpoint, rule) ->
                this.endpointRules.put(normalizeEndpoint(endpoint), toRateLimitRule(rule)));
    }

    public RateLimitRule resolve(String method, String endpointPath) {
        return endpointRules.getOrDefault(normalizeEndpoint(method + " " + endpointPath), defaultRule);
    }

    private static String normalizeEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("Endpoint rule must not be blank");
        }
        String[] parts = endpoint.trim().split("\\s+", 2);
        if (parts.length != 2 || !parts[0].matches("[A-Za-z]+")) {
            throw new IllegalArgumentException(
                    "Endpoint rule must use the format 'METHOD /path': " + endpoint);
        }
        return parts[0].toUpperCase(Locale.ROOT) + " "
                + EndpointPathNormalizer.normalize(parts[1]);
    }

    private static RateLimitRule toRateLimitRule(RateLimiterProperties.Rule rule) {
        if (rule == null) {
            throw new IllegalArgumentException("Endpoint rule configuration must not be null");
        }
        return new RateLimitRule(rule.getCapacity(), rule.getRefillTokensPerSecond());
    }
}
