package com.ratelimiter.util;

import com.ratelimiter.config.RateLimiterProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RedisKeyGeneratorTest {

    private final RedisKeyGenerator generator = new RedisKeyGenerator(propertiesWithPrefix("rl"));

    @Test
    void hashesClientIdentifierAndNormalizesMethodAndPath() {
        String key = generator.generate("sensitive-api-key", "get", "/api//search/?q=private");

        assertEquals(
                "rl:{"
                        + "5b55f7c9da2f3f6a2364db5d24a956b3969c41a58c542b402475e6592bd5d1c5"
                        + "}:GET:/api/search",
                key);
        assertFalse(key.contains("sensitive-api-key"));
        assertFalse(key.contains("private"));
    }

    @Test
    void equivalentPathsProduceTheSameKey() {
        assertEquals(
                generator.generate("client", "GET", "/api/search/"),
                generator.generate("client", "get", "api//search?query=ignored"));
        assertEquals(
                generator.generate("client", "GET", "/api/orders"),
                generator.generate("client", "GET", "/api/%6Frders/../orders"));
    }

    @Test
    void preHashedClientIdentifiersGenerateIdenticalKeys() {
        String clientHash = "5b55f7c9da2f3f6a2364db5d24a956b3969c41a58c542b402475e6592bd5d1c5";

        assertEquals(
                generator.generate("sensitive-api-key", "GET", "/api/search"),
                generator.generateHashed(clientHash, "GET", "/api/search"));
    }

    @Test
    void rejectsInvalidNamespaceAndMethod() {
        assertThrows(IllegalArgumentException.class,
                () -> new RedisKeyGenerator(propertiesWithPrefix("bad:prefix")));
        assertThrows(IllegalArgumentException.class,
                () -> generator.generate("client", "GET /", "/api/search"));
    }

    private static RateLimiterProperties propertiesWithPrefix(String prefix) {
        RateLimiterProperties properties = new RateLimiterProperties();
        properties.setRedisKeyPrefix(prefix);
        return properties;
    }
}
