package com.ratelimiter.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

@Component
public class RateLimiterMetrics {

    private final MeterRegistry registry;
    private final Counter allowedRequests;
    private final Counter blockedRequests;
    private final Counter failOpenRequests;
    private final Counter redisErrors;
    private final Timer requestLatency;
    private final Timer redisLatency;

    public RateLimiterMetrics(MeterRegistry registry) {
        this.registry = registry;
        allowedRequests = Counter.builder("rate_limiter_requests")
                .tag("outcome", "allowed")
                .register(registry);
        blockedRequests = Counter.builder("rate_limiter_requests")
                .tag("outcome", "blocked")
                .register(registry);
        failOpenRequests = Counter.builder("rate_limiter_requests")
                .tag("outcome", "fail_open")
                .register(registry);
        redisErrors = Counter.builder("rate_limiter_redis_errors").register(registry);
        requestLatency = Timer.builder("rate_limiter_request")
                .publishPercentileHistogram()
                .register(registry);
        redisLatency = Timer.builder("rate_limiter_redis_execution")
                .publishPercentileHistogram()
                .register(registry);
    }

    public Timer.Sample startRequest() {
        return Timer.start(registry);
    }

    public void finishRequest(Timer.Sample sample) {
        sample.stop(requestLatency);
    }

    public void recordAllowed() {
        allowedRequests.increment();
    }

    public void recordBlocked() {
        blockedRequests.increment();
    }

    public void recordFailOpen() {
        failOpenRequests.increment();
    }

    public <T> T executeRedis(Supplier<T> operation) {
        Timer.Sample sample = Timer.start(registry);
        try {
            return operation.get();
        } catch (RuntimeException exception) {
            redisErrors.increment();
            throw exception;
        } finally {
            sample.stop(redisLatency);
        }
    }
}
