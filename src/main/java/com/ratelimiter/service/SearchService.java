package com.ratelimiter.service;

import com.ratelimiter.dto.SearchResponse;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class SearchService {

    public SearchResponse search(String query) {
        return new SearchResponse(query, List.of());
    }
}
