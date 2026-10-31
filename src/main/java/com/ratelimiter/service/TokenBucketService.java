package com.ratelimiter.service;

import com.ratelimiter.model.RateLimitRule;
import com.ratelimiter.model.TokenBucketDecision;
import org.springframework.stereotype.Service;

@Service
public class TokenBucketService {

    private static final long DEFAULT_REQUEST_COST = 1;

    private final LuaScriptExecutor scriptExecutor;

    public TokenBucketService(LuaScriptExecutor scriptExecutor) {
        this.scriptExecutor = scriptExecutor;
    }

    public TokenBucketDecision consume(String redisKey, RateLimitRule rule) {
        return scriptExecutor.execute(
                redisKey, rule.capacity(), rule.refillTokensPerSecond(), DEFAULT_REQUEST_COST);
    }
}
