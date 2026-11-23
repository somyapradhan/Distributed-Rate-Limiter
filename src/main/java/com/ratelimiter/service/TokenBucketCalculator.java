package com.ratelimiter.service;

import com.ratelimiter.model.BucketState;
import com.ratelimiter.model.TokenBucketDecision;

public final class TokenBucketCalculator {

    private static final long REFILL_INTERVAL_MILLIS = 1_000;

    private TokenBucketCalculator() {
    }

    public static TokenBucketDecision evaluate(
            BucketState currentState,
            long capacity,
            long refillTokensPerSecond,
            long requestCost,
            long nowMillis) {
        if (capacity <= 0 || refillTokensPerSecond <= 0 || requestCost <= 0
                || capacity > Integer.MAX_VALUE || refillTokensPerSecond > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "Capacity and refill rate must be positive and no greater than 2^31 - 1");
        }
        if (requestCost > capacity) {
            throw new IllegalArgumentException("Request cost cannot exceed bucket capacity");
        }
        if (nowMillis < 0) {
            throw new IllegalArgumentException("Current time cannot be negative");
        }

        long effectiveNow = Math.max(nowMillis, currentState.lastRefillTimeMillis());
        long tokens = Math.min(currentState.availableTokens(), capacity);
        long lastRefillTime = currentState.lastRefillTimeMillis();

        if (tokens == capacity) {
            lastRefillTime = effectiveNow;
        } else {
            long elapsedMillis = effectiveNow - lastRefillTime;
            long elapsedSeconds = elapsedMillis / REFILL_INTERVAL_MILLIS;
            if (elapsedSeconds > 0) {
                long tokensNeeded = capacity - tokens;
                long secondsToFill = ceilDivide(tokensNeeded, refillTokensPerSecond);
                if (elapsedSeconds >= secondsToFill) {
                    tokens = capacity;
                    lastRefillTime = effectiveNow;
                } else {
                    tokens += elapsedSeconds * refillTokensPerSecond;
                    lastRefillTime += elapsedSeconds * REFILL_INTERVAL_MILLIS;
                }
            }
        }

        boolean allowed = tokens >= requestCost;
        if (allowed) {
            tokens -= requestCost;
        }

        long millisToNextRefill = millisToNextRefill(effectiveNow, lastRefillTime);
        long resetTimeMillis = tokens == capacity
                ? effectiveNow
                : effectiveNow + millisToNextRefill
                        + (ceilDivide(capacity - tokens, refillTokensPerSecond) - 1)
                        * REFILL_INTERVAL_MILLIS;
        long retryAfterMillis = allowed
                ? 0
                : millisToNextRefill
                        + (ceilDivide(requestCost - tokens, refillTokensPerSecond) - 1)
                        * REFILL_INTERVAL_MILLIS;

        return new TokenBucketDecision(
                allowed, tokens, lastRefillTime, retryAfterMillis, resetTimeMillis);
    }

    private static long millisToNextRefill(long nowMillis, long lastRefillTimeMillis) {
        long elapsedMillis = nowMillis - lastRefillTimeMillis;
        long remainder = elapsedMillis % REFILL_INTERVAL_MILLIS;
        return remainder == 0 ? REFILL_INTERVAL_MILLIS : REFILL_INTERVAL_MILLIS - remainder;
    }

    private static long ceilDivide(long dividend, long divisor) {
        return 1 + (dividend - 1) / divisor;
    }
}
