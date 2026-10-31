package com.ratelimiter.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ratelimiter.config.RateLimiterProperties;
import com.ratelimiter.dto.ClientIdentityRequiredResponse;
import com.ratelimiter.dto.RateLimitExceededResponse;
import com.ratelimiter.dto.RateLimiterUnavailableResponse;
import com.ratelimiter.exception.ClientIdentityException;
import com.ratelimiter.model.RateLimitRule;
import com.ratelimiter.model.TokenBucketDecision;
import com.ratelimiter.service.EndpointRuleResolver;
import com.ratelimiter.service.RateLimiterMetrics;
import com.ratelimiter.service.RateLimiterService;
import com.ratelimiter.util.EndpointPathNormalizer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger logger = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final String ACTUATOR_PATH = "/actuator";

    private final RateLimiterService rateLimiterService;
    private final EndpointRuleResolver endpointRuleResolver;
    private final RateLimiterProperties properties;
    private final ObjectMapper objectMapper;
    private final RateLimiterMetrics metrics;

    public RateLimitFilter(
            RateLimiterService rateLimiterService,
            EndpointRuleResolver endpointRuleResolver,
            RateLimiterProperties properties,
            ObjectMapper objectMapper,
            RateLimiterMetrics metrics) {
        this.rateLimiterService = rateLimiterService;
        this.endpointRuleResolver = endpointRuleResolver;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = EndpointPathNormalizer.pathWithinApplication(request);
        return path.equals(ACTUATOR_PATH)
                || path.startsWith(ACTUATOR_PATH + "/")
                || path.equals("/rate-limit")
                || path.startsWith("/rate-limit/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        Timer.Sample sample = metrics.startRequest();
        try {
            enforceLimit(request, response, filterChain);
        } finally {
            metrics.finishRequest(sample);
        }
    }

    private void enforceLimit(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String endpointPath = EndpointPathNormalizer.pathWithinApplication(request);
        RateLimitRule rule = endpointRuleResolver.resolve(request.getMethod(), endpointPath);
        TokenBucketDecision decision;
        try {
            decision = rateLimiterService.check(
                    request, properties.getClientIdentity().getStrategy(), rule);
        } catch (ClientIdentityException exception) {
            writeJson(response, HttpServletResponse.SC_UNAUTHORIZED,
                    new ClientIdentityRequiredResponse(
                            HttpServletResponse.SC_UNAUTHORIZED,
                            "Unauthorized",
                            "A valid client identity is required"));
            return;
        } catch (RedisConnectionFailureException | QueryTimeoutException exception) {
            logger.warn("Redis unavailable during rate-limit evaluation ({})",
                    exception.getClass().getSimpleName());
            if (properties.getRedisFailurePolicy() == RateLimiterProperties.RedisFailurePolicy.FAIL_OPEN) {
                metrics.recordFailOpen();
                filterChain.doFilter(request, response);
                return;
            }
            writeJson(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    new RateLimiterUnavailableResponse(
                            HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                            "Service Unavailable",
                            "Rate limiting is temporarily unavailable"));
            return;
        }

        response.setHeader("X-RateLimit-Limit", Long.toString(rule.capacity()));
        response.setHeader("X-RateLimit-Remaining", Long.toString(decision.remainingTokens()));
        response.setHeader("X-RateLimit-Reset", Long.toString(decision.resetTimeMillis() / 1000));

        if (decision.allowed()) {
            metrics.recordAllowed();
            filterChain.doFilter(request, response);
            return;
        }

        metrics.recordBlocked();
        long retryAfterSeconds = Math.max(1, (decision.retryAfterMillis() + 999) / 1000);
        response.setHeader("Retry-After", Long.toString(retryAfterSeconds));
        writeJson(response, HttpStatus.TOO_MANY_REQUESTS.value(),
                new RateLimitExceededResponse(
                        HttpStatus.TOO_MANY_REQUESTS.value(),
                        "Too Many Requests",
                        "API rate limit exceeded",
                        retryAfterSeconds,
                        decision.resetTimeMillis() / 1000));
    }

    private void writeJson(HttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
