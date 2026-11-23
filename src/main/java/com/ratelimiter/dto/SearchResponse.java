package com.ratelimiter.dto;

import java.util.List;

public record SearchResponse(String query, List<String> results) {
}
