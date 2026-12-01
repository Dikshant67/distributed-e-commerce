package com.ecommerce.order.constant;

public enum SagaStatus {
    STARTED,
    INVENTORY_RESERVED,
    PAYMENT_PENDING,
    PAYMENT_COMPLETED,
    COMPENSATING,
    COMPLETED,
    COMPENSATED,
    FAILED
}
