package com.ratelimiter.service;

import com.ratelimiter.dto.OrderRequest;
import com.ratelimiter.dto.OrderResponse;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class OrderService {

    public OrderResponse submit(OrderRequest request) {
        return new OrderResponse(UUID.randomUUID().toString(), "accepted");
    }
}
