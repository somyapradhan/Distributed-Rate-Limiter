package com.ratelimiter.util;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import org.springframework.web.util.UriUtils;

public final class EndpointPathNormalizer {

    private EndpointPathNormalizer() {
    }

    public static String normalize(String endpointPath) {
        if (endpointPath == null || endpointPath.isBlank()) {
            return "/";
        }

        String path = endpointPath.split("\\?", 2)[0].trim();
        if (path.isEmpty()) {
            return "/";
        }
        path = UriUtils.decode(path, StandardCharsets.UTF_8);
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        Deque<String> segments = new ArrayDeque<>();
        for (String segment : path.split("/")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                if (!segments.isEmpty()) {
                    segments.removeLast();
                }
            } else {
                segments.addLast(segment);
            }
        }
        return segments.isEmpty() ? "/" : "/" + String.join("/", segments);
    }

    public static String pathWithinApplication(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return normalize(path);
    }
}
