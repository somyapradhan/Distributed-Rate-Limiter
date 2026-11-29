package com.ratelimiter.controller;

import com.ratelimiter.dto.BucketAdminRequest;
import com.ratelimiter.dto.BucketResetResponse;
import com.ratelimiter.dto.BucketStatusResponse;
import com.ratelimiter.dto.StatusResponse;
import com.ratelimiter.model.BucketStatus;
import com.ratelimiter.service.RedisAdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

@RestController
@Validated
@RequestMapping("/rate-limit")
public class RateLimitAdminController {

    private final RedisAdminService redisAdminService;

    public RateLimitAdminController(RedisAdminService redisAdminService) {
        this.redisAdminService = redisAdminService;
    }

    @GetMapping("/ping")
    public StatusResponse ping() {
        return new StatusResponse("ok");
    }

    @GetMapping("/status")
    public BucketStatusResponse status(
            @RequestParam @NotBlank String clientIdentifierHash,
            @RequestParam @NotBlank String method,
            @RequestParam @NotBlank String endpointPath) {
        return toResponse(redisAdminService.inspect(clientIdentifierHash, method, endpointPath));
    }

    @PostMapping("/reset")
    public BucketResetResponse reset(@Valid @RequestBody BucketAdminRequest request) {
        return new BucketResetResponse(redisAdminService.reset(
                request.clientIdentifierHash(), request.method(), request.endpointPath()));
    }

    private static BucketStatusResponse toResponse(BucketStatus status) {
        return new BucketStatusResponse(
                status.exists(),
                status.availableTokens(),
                status.lastRefillTimeMillis(),
                status.ttlMillis());
    }
}
