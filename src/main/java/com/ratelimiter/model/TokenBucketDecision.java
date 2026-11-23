package com.ratelimiter.model;

public record TokenBucketDecision(
        boolean allowed,
        long remainingTokens,
        long lastRefillTimeMillis,
        long retryAfterMillis,
        long resetTimeMillis) {
}
