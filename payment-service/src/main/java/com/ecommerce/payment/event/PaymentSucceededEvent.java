package com.ecommerce.payment.event;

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
public class PaymentSucceededEvent {

    private String eventId;

    private String orderId;

    private String paymentId;

    private String gatewayPaymentId;

    private BigDecimal amount;

    private LocalDateTime occurredAt;
}
