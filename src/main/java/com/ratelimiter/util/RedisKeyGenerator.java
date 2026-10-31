package com.ratelimiter.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import com.ratelimiter.config.RateLimiterProperties;
import org.springframework.stereotype.Component;

@Component
public class RedisKeyGenerator {

    private final String keyPrefix;

    public RedisKeyGenerator(RateLimiterProperties properties) {
        String keyPrefix = properties.getRedisKeyPrefix();
        if (keyPrefix == null || keyPrefix.isBlank() || keyPrefix.contains(":")) {
            throw new IllegalArgumentException("Redis key prefix must be a non-empty namespace without colons");
        }
        this.keyPrefix = keyPrefix;
    }

    public String generate(String clientIdentifier, String method, String endpointPath) {
        if (clientIdentifier == null || clientIdentifier.isBlank()) {
            throw new IllegalArgumentException("Client identifier must not be blank");
        }
        return generateHashed(hash(clientIdentifier), method, endpointPath);
    }

    public String generateHashed(String clientIdentifierHash, String method, String endpointPath) {
        if (clientIdentifierHash == null || !clientIdentifierHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Client identifier hash must be a SHA-256 hex digest");
        }
        if (method == null || !method.matches("[A-Za-z]+")) {
            throw new IllegalArgumentException("HTTP method is invalid");
        }

        String normalizedPath = EndpointPathNormalizer.normalize(endpointPath);
        return keyPrefix + ":{" + clientIdentifierHash + "}:"
                + method.toUpperCase(Locale.ROOT) + ":" + normalizedPath;
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
