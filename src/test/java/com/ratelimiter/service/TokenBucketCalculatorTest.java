package com.ratelimiter.service;

import com.ratelimiter.model.BucketState;
import com.ratelimiter.model.TokenBucketDecision;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenBucketCalculatorTest {

    @Test
    void initializesAndConsumesFromFullBucket() {
        TokenBucketDecision decision = TokenBucketCalculator.evaluate(
                new BucketState(10, 1_000), 10, 2, 1, 1_000);

        assertTrue(decision.allowed());
        assertEquals(9, decision.remainingTokens());
        assertEquals(1_000, decision.lastRefillTimeMillis());
        assertEquals(2_000, decision.resetTimeMillis());
    }

    @Test
    void rejectsWhenBucketIsEmptyAndCalculatesRetryAfter() {
        TokenBucketDecision decision = TokenBucketCalculator.evaluate(
                new BucketState(0, 1_000), 10, 2, 1, 1_000);

        assertFalse(decision.allowed());
        assertEquals(0, decision.remainingTokens());
        assertEquals(1_000, decision.retryAfterMillis());
        assertEquals(6_000, decision.resetTimeMillis());
    }

    @Test
    void refillsOnlyWholeSecondsAndPreservesSubSecondRemainder() {
        TokenBucketDecision decision = TokenBucketCalculator.evaluate(
                new BucketState(1, 1_000), 10, 2, 1, 3_500);

        assertTrue(decision.allowed());
        assertEquals(4, decision.remainingTokens());
        assertEquals(3_000, decision.lastRefillTimeMillis());
        assertEquals(6_000, decision.resetTimeMillis());
    }

    @Test
    void capsRefillAtCapacityAndDoesNotBankTimeWhileFull() {
        TokenBucketDecision decision = TokenBucketCalculator.evaluate(
                new BucketState(9, 1_000), 10, 5, 1, 10_500);

        assertTrue(decision.allowed());
        assertEquals(9, decision.remainingTokens());
        assertEquals(10_500, decision.lastRefillTimeMillis());
        assertEquals(11_500, decision.resetTimeMillis());
    }

    @Test
    void retainsFractionalElapsedTimeAfterRefill() {
        TokenBucketDecision decision = TokenBucketCalculator.evaluate(
                new BucketState(0, 1_000), 10, 1, 1, 2_500);

        assertTrue(decision.allowed());
        assertEquals(0, decision.remainingTokens());
        assertEquals(2_000, decision.lastRefillTimeMillis());
        assertEquals(12_000, decision.resetTimeMillis());
    }

    @Test
    void usesAvailableFractionOfASecondForRetryAfter() {
        TokenBucketDecision decision = TokenBucketCalculator.evaluate(
                new BucketState(0, 1_000), 10, 1, 1, 1_700);

        assertFalse(decision.allowed());
        assertEquals(300, decision.retryAfterMillis());
        assertEquals(11_000, decision.resetTimeMillis());
    }

    @Test
    void capsStateWhenCapacityIsReduced() {
        TokenBucketDecision decision = TokenBucketCalculator.evaluate(
                new BucketState(12, 1_000), 5, 1, 1, 2_000);

        assertTrue(decision.allowed());
        assertEquals(4, decision.remainingTokens());
        assertEquals(2_000, decision.lastRefillTimeMillis());
    }

    @Test
    void rejectsInvalidRulesAndRequestCosts() {
        assertThrows(IllegalArgumentException.class,
                () -> TokenBucketCalculator.evaluate(new BucketState(0, 0), 0, 1, 1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> TokenBucketCalculator.evaluate(new BucketState(0, 0), 2, 1, 3, 0));
    }
}
