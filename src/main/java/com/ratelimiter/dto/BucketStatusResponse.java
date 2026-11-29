package com.ratelimiter.dto;

public record BucketStatusResponse(
        boolean exists,
        long availableTokens,
        long lastRefillTimeMillis,
        long ttlMillis) {
}
