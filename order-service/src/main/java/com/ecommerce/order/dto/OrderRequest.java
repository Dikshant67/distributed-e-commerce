package com.ecommerce.order.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class OrderRequest {

    private String skuCode;

    @Min(value = 1, message = "quantity must be at least 1")
    private Integer quantity;

    @NotNull(message = "price is mandatory")
    private BigDecimal price;

    private String paymentMethod;

    public OrderRequest(String skuCode, Integer quantity, BigDecimal price) {
        this.skuCode = skuCode;
        this.quantity = quantity;
        this.price = price;
        this.paymentMethod = "CARD";
    }

    public String resolvedPaymentMethod() {
        return (paymentMethod == null || paymentMethod.isBlank()) ? "CARD" : paymentMethod.trim().toUpperCase();
    }
}
