package com.ratelimiter.dto;

import jakarta.validation.constraints.NotBlank;

public record BucketAdminRequest(
        @NotBlank String clientIdentifierHash,
        @NotBlank String method,
        @NotBlank String endpointPath) {
}
