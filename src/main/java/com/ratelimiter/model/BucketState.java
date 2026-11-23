package com.ratelimiter.model;

public record BucketState(long availableTokens, long lastRefillTimeMillis) {
    public BucketState {
        if (availableTokens < 0) {
            throw new IllegalArgumentException("Available tokens cannot be negative");
        }
        if (lastRefillTimeMillis < 0) {
            throw new IllegalArgumentException("Last refill time cannot be negative");
        }
    }
}
