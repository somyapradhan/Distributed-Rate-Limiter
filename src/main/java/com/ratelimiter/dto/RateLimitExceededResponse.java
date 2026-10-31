package com.ratelimiter.dto;

public record RateLimitExceededResponse(
        int status,
        String error,
        String message,
        long retryAfter,
        long resetTime) {
}
