package com.ecommerce.order.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PaymentResponse {

    @JsonAlias({"paymentId", "PaymentId"})
    private Long paymentId;

    private String orderId;

    private BigDecimal amount;

    private String paymentStatus;

    private String transactionId;
}
