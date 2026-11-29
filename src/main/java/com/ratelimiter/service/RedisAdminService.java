package com.ratelimiter.service;

import com.ratelimiter.model.BucketStatus;
import com.ratelimiter.util.RedisKeyGenerator;
import org.springframework.stereotype.Service;

@Service
public class RedisAdminService {

    private final RedisKeyGenerator keyGenerator;
    private final LuaScriptExecutor scriptExecutor;
    private final EndpointRuleResolver endpointRuleResolver;

    public RedisAdminService(
            RedisKeyGenerator keyGenerator,
            LuaScriptExecutor scriptExecutor,
            EndpointRuleResolver endpointRuleResolver) {
        this.keyGenerator = keyGenerator;
        this.scriptExecutor = scriptExecutor;
        this.endpointRuleResolver = endpointRuleResolver;
    }

    public BucketStatus inspect(String clientIdentifierHash, String method, String endpointPath) {
        String key = keyGenerator.generateHashed(clientIdentifierHash, method, endpointPath);
        var rule = endpointRuleResolver.resolve(method, endpointPath);
        return scriptExecutor.inspect(key, rule.capacity(), rule.refillTokensPerSecond());
    }

    public boolean reset(String clientIdentifierHash, String method, String endpointPath) {
        return scriptExecutor.reset(keyGenerator.generateHashed(clientIdentifierHash, method, endpointPath));
    }
}
