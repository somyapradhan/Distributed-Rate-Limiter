package com.ratelimiter.integration;

import com.ratelimiter.model.BucketStatus;
import com.ratelimiter.model.TokenBucketDecision;
import com.ratelimiter.service.LuaScriptExecutor;
import com.ratelimiter.service.RateLimiterMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class RedisLuaIntegrationTest {

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
                    .withExposedPorts(6379);

    private static final List<LettuceConnectionFactory> CONNECTIONS = new ArrayList<>();
    private static final List<LuaScriptExecutor> EXECUTORS = new ArrayList<>();

    @BeforeAll
    static void createIndependentRedisClients() {
        for (int index = 0; index < 3; index++) {
            LettuceConnectionFactory connectionFactory =
                    new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
            connectionFactory.afterPropertiesSet();
            CONNECTIONS.add(connectionFactory);

            StringRedisTemplate redisTemplate = new StringRedisTemplate(connectionFactory);
            redisTemplate.afterPropertiesSet();
            EXECUTORS.add(new LuaScriptExecutor(
                    redisTemplate, new RateLimiterMetrics(new SimpleMeterRegistry())));
        }
    }

    @AfterAll
    static void closeRedisClients() {
        CONNECTIONS.forEach(LettuceConnectionFactory::destroy);
    }

    @Test
    void executesLuaAndPersistsHashWithExpirationAndResetSupport() {
        String key = key();
        TokenBucketDecision decision = EXECUTORS.getFirst().execute(key, 2, 1, 1);

        assertTrue(decision.allowed());
        assertEquals(1, decision.remainingTokens());
        BucketStatus status = EXECUTORS.getFirst().inspect(key, 2, 1);
        assertTrue(status.exists());
        assertEquals(1, status.availableTokens());
        assertTrue(status.lastRefillTimeMillis() > 0);
        assertTrue(status.ttlMillis() > 0);

        assertTrue(EXECUTORS.getFirst().reset(key));
        assertFalse(EXECUTORS.getFirst().inspect(key, 2, 1).exists());
        assertFalse(EXECUTORS.getFirst().reset(key));
    }

    @Test
    void maintainsIndependentBucketsForDifferentKeys() {
        String clientOne = key();
        String clientTwo = key();

        assertTrue(EXECUTORS.getFirst().execute(clientOne, 1, 1, 1).allowed());
        assertFalse(EXECUTORS.getFirst().execute(clientOne, 1, 1, 1).allowed());
        assertTrue(EXECUTORS.getFirst().execute(clientTwo, 1, 1, 1).allowed());
    }

    @Test
    void refillsAndExpiresBuckets() throws InterruptedException {
        String refillKey = key();
        assertTrue(EXECUTORS.getFirst().execute(refillKey, 1, 1, 1).allowed());
        assertFalse(EXECUTORS.getFirst().execute(refillKey, 1, 1, 1).allowed());
        Thread.sleep(1_100);
        assertEquals(1, EXECUTORS.getFirst().inspect(refillKey, 1, 1).availableTokens());
        assertTrue(EXECUTORS.getFirst().execute(refillKey, 1, 1, 1).allowed());

        String expiringKey = key();
        assertTrue(EXECUTORS.getFirst().execute(expiringKey, 1, 1, 1).allowed());
        Thread.sleep(2_100);
        assertFalse(EXECUTORS.getFirst().inspect(expiringKey, 1, 1).exists());
        assertTrue(EXECUTORS.getFirst().execute(expiringKey, 1, 1, 1).allowed());
    }

    @Test
    void threeIndependentClientsShareOneAtomicGlobalQuota() throws Exception {
        String key = key();
        int requestCount = 120;
        int capacity = 20;
        int refillRate = 1;
        ExecutorService workers = Executors.newFixedThreadPool(24);
        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (int index = 0; index < requestCount; index++) {
                LuaScriptExecutor executor = EXECUTORS.get(index % EXECUTORS.size());
                results.add(workers.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent test did not start");
                    }
                    return executor.execute(key, capacity, refillRate, 1).allowed();
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            long startNanos = System.nanoTime();
            start.countDown();
            int allowed = 0;
            for (Future<Boolean> result : results) {
                if (result.get(10, TimeUnit.SECONDS)) {
                    allowed++;
                }
            }
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            long maximumWithEarnedRefill = capacity + (elapsedMillis / 1_000 + 1) * refillRate;
            assertTrue(allowed <= maximumWithEarnedRefill,
                    "Allowed requests exceeded capacity plus elapsed refill allowance");
            assertTrue(allowed >= capacity, "Initial bucket capacity was not available");
        } finally {
            workers.shutdownNow();
        }
    }

    private static String key() {
        return "integration:{" + UUID.randomUUID() + "}:POST:/api/orders";
    }
}
