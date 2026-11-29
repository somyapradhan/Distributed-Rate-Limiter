package com.ratelimiter.dto;

public record AdminUnauthorizedResponse(int status, String error, String message) {
}
