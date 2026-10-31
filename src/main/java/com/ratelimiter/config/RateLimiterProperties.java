package com.ratelimiter.config;

import com.ratelimiter.model.ClientIdentityStrategy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "rate-limiter")
public class RateLimiterProperties {

    @NotBlank
    @Pattern(regexp = "[A-Za-z0-9._-]+")
    private String redisKeyPrefix = "rl";

    @Valid
    @NotNull
    private Rule defaultRule = new Rule();

    @Valid
    private Map<String, Rule> endpointRules = new LinkedHashMap<>();

    @Valid
    @NotNull
    private ClientIdentity clientIdentity = new ClientIdentity();

    @Valid
    @NotNull
    private Admin admin = new Admin();

    @NotNull
    private RedisFailurePolicy redisFailurePolicy = RedisFailurePolicy.FAIL_CLOSED;

    public String getRedisKeyPrefix() {
        return redisKeyPrefix;
    }

    public void setRedisKeyPrefix(String redisKeyPrefix) {
        this.redisKeyPrefix = redisKeyPrefix;
    }

    public Rule getDefaultRule() {
        return defaultRule;
    }

    public void setDefaultRule(Rule defaultRule) {
        this.defaultRule = defaultRule;
    }

    public Map<String, Rule> getEndpointRules() {
        return endpointRules;
    }

    public void setEndpointRules(Map<String, Rule> endpointRules) {
        this.endpointRules = endpointRules;
    }

    public ClientIdentity getClientIdentity() {
        return clientIdentity;
    }

    public void setClientIdentity(ClientIdentity clientIdentity) {
        this.clientIdentity = clientIdentity;
    }

    public Admin getAdmin() {
        return admin;
    }

    public void setAdmin(Admin admin) {
        this.admin = admin;
    }

    public RedisFailurePolicy getRedisFailurePolicy() {
        return redisFailurePolicy;
    }

    public void setRedisFailurePolicy(RedisFailurePolicy redisFailurePolicy) {
        this.redisFailurePolicy = redisFailurePolicy;
    }

    public static class Rule {

        @Positive
        @Max(Integer.MAX_VALUE)
        private long capacity = 100;

        @Positive
        @Max(Integer.MAX_VALUE)
        private long refillTokensPerSecond = 10;

        public long getCapacity() {
            return capacity;
        }

        public void setCapacity(long capacity) {
            this.capacity = capacity;
        }

        public long getRefillTokensPerSecond() {
            return refillTokensPerSecond;
        }

        public void setRefillTokensPerSecond(long refillTokensPerSecond) {
            this.refillTokensPerSecond = refillTokensPerSecond;
        }
    }

    public static class ClientIdentity {

        @NotNull
        private ClientIdentityStrategy strategy = ClientIdentityStrategy.API_KEY;

        @NotBlank
        private String apiKeyHeader = "X-API-Key";

        private String trustedProxies = "";

        public ClientIdentityStrategy getStrategy() {
            return strategy;
        }

            public void setStrategy(ClientIdentityStrategy strategy) {
                this.strategy = strategy;
            }

        public String getApiKeyHeader() {
            return apiKeyHeader;
        }

        public void setApiKeyHeader(String apiKeyHeader) {
            this.apiKeyHeader = apiKeyHeader;
        }

        public String getTrustedProxies() {
            return trustedProxies;
        }

        public void setTrustedProxies(String trustedProxies) {
            this.trustedProxies = trustedProxies;
        }
    }

    public static class Admin {

        private String apiToken = "";

        public String getApiToken() {
            return apiToken;
        }

        public void setApiToken(String apiToken) {
            this.apiToken = apiToken;
        }
    }

    public enum RedisFailurePolicy {
        FAIL_OPEN,
        FAIL_CLOSED
    }
}
