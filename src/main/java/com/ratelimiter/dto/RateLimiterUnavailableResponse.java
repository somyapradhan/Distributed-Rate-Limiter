package com.ratelimiter.dto;

public record RateLimiterUnavailableResponse(int status, String error, String message) {
}
