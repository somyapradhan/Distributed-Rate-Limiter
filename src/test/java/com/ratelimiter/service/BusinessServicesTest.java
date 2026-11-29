package com.ratelimiter.service;

import com.ratelimiter.dto.OrderRequest;
import com.ratelimiter.dto.OrderResponse;
import com.ratelimiter.dto.SearchResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class BusinessServicesTest {

    @Test
    void createsAcceptedOrderResponse() {
        OrderResponse response = new OrderService().submit(new OrderRequest("book", 2));

        assertNotNull(response.orderId());
        assertEquals("accepted", response.status());
    }

    @Test
    void returnsEmptyDemoSearchResultsForTheQuery() {
        SearchResponse response = new SearchService().search("term");

        assertEquals("term", response.query());
        assertFalse(response.results().iterator().hasNext());
    }
}
