package com.ratelimiter.model;

public record RateLimitRule(long capacity, long refillTokensPerSecond) {
    public RateLimitRule {
        if (capacity <= 0 || refillTokensPerSecond <= 0
                || capacity > Integer.MAX_VALUE || refillTokensPerSecond > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "Capacity and refill rate must be positive and no greater than 2^31 - 1");
        }
    }
}
