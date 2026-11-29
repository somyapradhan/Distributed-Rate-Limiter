package com.ratelimiter.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ratelimiter.config.RateLimiterProperties;
import com.ratelimiter.dto.AdminUnauthorizedResponse;
import com.ratelimiter.util.EndpointPathNormalizer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AdminApiKeyFilter extends OncePerRequestFilter {

    private static final String ADMIN_PATH = "/rate-limit";
    private static final String ADMIN_TOKEN_HEADER = "X-Admin-Token";

    private final RateLimiterProperties properties;
    private final ObjectMapper objectMapper;

    public AdminApiKeyFilter(RateLimiterProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = EndpointPathNormalizer.pathWithinApplication(request);
        return !path.equals(ADMIN_PATH) && !path.startsWith(ADMIN_PATH + "/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String expectedToken = properties.getAdmin().getApiToken();
        String suppliedToken = request.getHeader(ADMIN_TOKEN_HEADER);
        if (expectedToken == null || expectedToken.isBlank()
                || suppliedToken == null
                || !tokensMatch(expectedToken, suppliedToken)) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType("application/json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            objectMapper.writeValue(response.getOutputStream(),
                    new AdminUnauthorizedResponse(401, "Unauthorized", "Administrative access denied"));
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static boolean tokensMatch(String expected, String supplied) {
        try {
            byte[] expectedHash = MessageDigest.getInstance("SHA-256")
                    .digest(expected.getBytes(StandardCharsets.UTF_8));
            byte[] suppliedHash = MessageDigest.getInstance("SHA-256")
                    .digest(supplied.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(expectedHash, suppliedHash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
