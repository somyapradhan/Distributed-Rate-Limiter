package com.ratelimiter.model;

public record BucketStatus(
        boolean exists,
        long availableTokens,
        long lastRefillTimeMillis,
        long ttlMillis) {
}
