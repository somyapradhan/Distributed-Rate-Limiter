package com.ratelimiter.service;

import com.ratelimiter.model.TokenBucketDecision;
import com.ratelimiter.model.BucketStatus;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

@Service
public class LuaScriptExecutor {

    private final StringRedisTemplate redisTemplate;
    private final RateLimiterMetrics metrics;
    private final DefaultRedisScript<List> tokenBucketScript;
    private final DefaultRedisScript<List> bucketStatusScript;
    private final DefaultRedisScript<Long> bucketResetScript;

    public LuaScriptExecutor(StringRedisTemplate redisTemplate, RateLimiterMetrics metrics) {
        this.redisTemplate = redisTemplate;
        this.metrics = metrics;
        this.tokenBucketScript = loadListScript("lua/token_bucket.lua");
        this.bucketStatusScript = loadListScript("lua/bucket_status.lua");
        this.bucketResetScript = loadLongScript("lua/bucket_reset.lua");
    }

    public TokenBucketDecision execute(String key, long capacity, long refillRate, long requestCost) {
        List<?> result = metrics.executeRedis(() -> redisTemplate.execute(
                tokenBucketScript,
                List.of(key),
                Long.toString(capacity),
                Long.toString(refillRate),
                Long.toString(requestCost)));

        if (result == null || result.size() != 5) {
            throw new IllegalStateException("Redis returned an invalid token bucket result");
        }

        long allowed = resultNumber(result, 0);
        long remainingTokens = resultNumber(result, 1);
        long lastRefillTimeMillis = resultNumber(result, 2);
        long retryAfterMillis = resultNumber(result, 3);
        long resetTimeMillis = resultNumber(result, 4);
        if ((allowed != 0 && allowed != 1) || remainingTokens < 0
                || lastRefillTimeMillis < 0 || retryAfterMillis < 0 || resetTimeMillis < 0) {
            throw new IllegalStateException("Redis returned an invalid token bucket decision");
        }

        return new TokenBucketDecision(
                allowed == 1, remainingTokens, lastRefillTimeMillis, retryAfterMillis, resetTimeMillis);
    }

    public BucketStatus inspect(String key, long capacity, long refillRate) {
        List<?> result = metrics.executeRedis(() -> redisTemplate.execute(
                bucketStatusScript, List.of(key), Long.toString(capacity), Long.toString(refillRate)));
        if (result == null || result.size() != 4) {
            throw new IllegalStateException("Redis returned an invalid bucket status");
        }
        long exists = resultNumber(result, 0);
        long availableTokens = resultNumber(result, 1);
        long lastRefillTimeMillis = resultNumber(result, 2);
        long ttlMillis = resultNumber(result, 3);
        if ((exists != 0 && exists != 1) || availableTokens < 0 || lastRefillTimeMillis < 0) {
            throw new IllegalStateException("Redis returned an invalid bucket status");
        }
        return new BucketStatus(exists == 1, availableTokens, lastRefillTimeMillis, ttlMillis);
    }

    public boolean reset(String key) {
        Long deleted = metrics.executeRedis(() -> redisTemplate.execute(bucketResetScript, List.of(key)));
        if (deleted == null || deleted < 0 || deleted > 1) {
            throw new IllegalStateException("Redis returned an invalid bucket reset result");
        }
        return deleted == 1;
    }

    private static long resultNumber(List<?> result, int index) {
        Object value = result.get(index);
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new IllegalStateException("Redis returned a non-numeric token bucket field");
    }

    private static DefaultRedisScript<List> loadListScript(String resourcePath) {
        try (InputStream input = new ClassPathResource(resourcePath).getInputStream()) {
            String scriptText = StreamUtils.copyToString(
                    input, StandardCharsets.UTF_8);
            return new DefaultRedisScript<>(scriptText, List.class);
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to load Redis script: " + resourcePath, exception);
        }
    }

    private static DefaultRedisScript<Long> loadLongScript(String resourcePath) {
        try (InputStream input = new ClassPathResource(resourcePath).getInputStream()) {
            String scriptText = StreamUtils.copyToString(input, StandardCharsets.UTF_8);
            return new DefaultRedisScript<>(scriptText, Long.class);
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to load Redis script: " + resourcePath, exception);
        }
    }
}
