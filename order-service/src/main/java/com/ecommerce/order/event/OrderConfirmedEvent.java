package com.ecommerce.order.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderConfirmedEvent {

    private String eventId;

    private String orderId;

    private String skuCode;

    private Integer quantity;

    private BigDecimal price;

    private LocalDateTime occurredAt;
}
