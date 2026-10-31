package com.ratelimiter.service;

import com.ratelimiter.config.RateLimiterProperties;
import com.ratelimiter.exception.ClientIdentityException;
import com.ratelimiter.model.ClientIdentityStrategy;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class ClientIdentifierResolver {

    private static final String GLOBAL_IDENTIFIER = "global";

    private final String apiKeyHeader;
    private final Set<String> trustedProxies;

    public ClientIdentifierResolver(RateLimiterProperties properties) {
        String apiKeyHeader = properties.getClientIdentity().getApiKeyHeader();
        String trustedProxyAddresses = properties.getClientIdentity().getTrustedProxies();
        if (apiKeyHeader == null || apiKeyHeader.isBlank()) {
            throw new IllegalArgumentException("API key header must not be blank");
        }
        this.apiKeyHeader = apiKeyHeader;
        this.trustedProxies = parseTrustedProxies(trustedProxyAddresses);
    }

    public String resolve(HttpServletRequest request, ClientIdentityStrategy strategy) {
        return switch (strategy) {
            case API_KEY -> requireIdentifier(request.getHeader(apiKeyHeader), "API key");
            case USER_ID -> {
                if (request.getUserPrincipal() == null) {
                    throw new ClientIdentityException("An authenticated principal is required");
                }
                yield requireIdentifier(request.getUserPrincipal().getName(), "Authenticated principal");
            }
            case IP -> resolveIpAddress(request);
            case GLOBAL -> GLOBAL_IDENTIFIER;
        };
    }

    private String resolveIpAddress(HttpServletRequest request) {
        String remoteAddress = normalizeIpAddress(request.getRemoteAddr());
        if (!trustedProxies.contains(remoteAddress)) {
            return remoteAddress;
        }

        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor == null || forwardedFor.isBlank()) {
            return remoteAddress;
        }

        List<String> forwardedAddresses = parseForwardedAddresses(forwardedFor);
        String resolvedAddress = remoteAddress;
        for (int index = forwardedAddresses.size() - 1; index >= 0; index--) {
            if (!trustedProxies.contains(resolvedAddress)) {
                break;
            }
            resolvedAddress = forwardedAddresses.get(index);
        }
        return resolvedAddress;
    }

    private static Set<String> parseTrustedProxies(String addresses) {
        Set<String> result = new HashSet<>();
        if (addresses == null || addresses.isBlank()) {
            return Set.of();
        }
        for (String address : addresses.split(",")) {
            result.add(normalizeIpAddress(address.trim()));
        }
        return Set.copyOf(result);
    }

    private static List<String> parseForwardedAddresses(String forwardedFor) {
        List<String> addresses = new ArrayList<>();
        try {
            for (String address : forwardedFor.split(",")) {
                addresses.add(normalizeIpAddress(address.trim()));
            }
            return addresses;
        } catch (IllegalArgumentException exception) {
            return List.of();
        }
    }

    private static String normalizeIpAddress(String address) {
        if (address == null || address.isBlank()) {
            throw new IllegalArgumentException("IP address must not be blank");
        }
        String value = address.trim();
        boolean ipv4 = value.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
        boolean ipv6 = value.matches("[0-9a-fA-F:]+") && value.contains(":");
        if (!ipv4 && !ipv6) {
            throw new IllegalArgumentException("IP address must be an IPv4 or IPv6 literal");
        }
        if (ipv4) {
            String[] octets = value.split("\\.");
            for (String octet : octets) {
                if (Integer.parseInt(octet) > 255) {
                    throw new IllegalArgumentException("IPv4 address is invalid");
                }
            }
            return Arrays.stream(octets)
                    .map(Integer::parseInt)
                    .map(String::valueOf)
                    .collect(java.util.stream.Collectors.joining("."));
        }
        try {
            return InetAddress.getByName(value).getHostAddress();
        } catch (UnknownHostException exception) {
            throw new IllegalArgumentException("IP address is invalid", exception);
        }
    }

    private static String requireIdentifier(String value, String description) {
        if (value == null || value.isBlank()) {
            throw new ClientIdentityException(description + " is required");
        }
        return value;
    }
}
