package com.ratelimiter.dto;

public record ClientIdentityRequiredResponse(int status, String error, String message) {
}
