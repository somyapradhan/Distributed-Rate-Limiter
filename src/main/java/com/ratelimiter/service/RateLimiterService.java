package com.ratelimiter.service;

import com.ratelimiter.model.ClientIdentityStrategy;
import com.ratelimiter.model.RateLimitRule;
import com.ratelimiter.model.TokenBucketDecision;
import com.ratelimiter.util.EndpointPathNormalizer;
import com.ratelimiter.util.RedisKeyGenerator;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;

@Service
public class RateLimiterService {

    private final ClientIdentifierResolver clientIdentifierResolver;
    private final RedisKeyGenerator redisKeyGenerator;
    private final TokenBucketService tokenBucketService;

    public RateLimiterService(
            ClientIdentifierResolver clientIdentifierResolver,
            RedisKeyGenerator redisKeyGenerator,
            TokenBucketService tokenBucketService) {
        this.clientIdentifierResolver = clientIdentifierResolver;
        this.redisKeyGenerator = redisKeyGenerator;
        this.tokenBucketService = tokenBucketService;
    }

    public TokenBucketDecision check(
            HttpServletRequest request,
            ClientIdentityStrategy identityStrategy,
            RateLimitRule rule) {
        String clientIdentifier = clientIdentifierResolver.resolve(request, identityStrategy);
        String endpointPath = EndpointPathNormalizer.pathWithinApplication(request);
        String key = redisKeyGenerator.generate(clientIdentifier, request.getMethod(), endpointPath);
        return tokenBucketService.consume(key, rule);
    }
}
