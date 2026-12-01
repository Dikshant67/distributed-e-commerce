package com.ecommerce.order.saga;

import com.ecommerce.order.event.PaymentFailedEvent;
import com.ecommerce.order.event.PaymentSucceededEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class SagaEventConsumer {

    private final OrderSagaOrchestrator orchestrator;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "payment-succeeded", groupId = "order-saga-group")
    public void handlePaymentSuccess(String payload) {
        try {
            PaymentSucceededEvent event = objectMapper.readValue(payload, PaymentSucceededEvent.class);
            log.info("Consumed PaymentSucceededEvent for orderId={}", event.getOrderId());
            orchestrator.handlePaymentSuccess(event);
        } catch (JsonProcessingException e) {
            log.error("Failed to deserialize PaymentSucceededEvent: {}", payload, e);
            throw new IllegalArgumentException("Invalid PaymentSucceededEvent payload", e);
        }
    }

    @KafkaListener(topics = "payment-failed", groupId = "order-saga-group")
    public void handlePaymentFailure(String payload) {
        try {
            PaymentFailedEvent event = objectMapper.readValue(payload, PaymentFailedEvent.class);
            log.info("Consumed PaymentFailedEvent for orderId={}", event.getOrderId());
            orchestrator.handlePaymentFailure(event);
        } catch (JsonProcessingException e) {
            log.error("Failed to deserialize PaymentFailedEvent: {}", payload, e);
            throw new IllegalArgumentException("Invalid PaymentFailedEvent payload", e);
        }
    }
}
