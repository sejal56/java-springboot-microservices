package com.example.orders;

import java.math.BigDecimal;
import java.time.Instant;

public record OrderResponse(
        Long id,
        String customerName,
        String product,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal total,
        Instant createdAt) {

    static OrderResponse from(Order order) {
        return new OrderResponse(order.getId(), order.getCustomerName(), order.getProduct(),
                order.getQuantity(), order.getUnitPrice(), order.total(), order.getCreatedAt());
    }
}
