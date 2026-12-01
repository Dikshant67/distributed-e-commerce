package com.ecommerce.payment.service;

import com.ecommerce.payment.config.KafkaTopicConfig;
import com.ecommerce.payment.entity.PaymentOutboxEvent;
import com.ecommerce.payment.enums.OutboxStatus;
import com.ecommerce.payment.event.PaymentFailedEvent;
import com.ecommerce.payment.event.PaymentSucceededEvent;
import com.ecommerce.payment.repository.PaymentOutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PaymentOutboxService {

    private static final int MAX_RETRIES = 5;

    private final PaymentOutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public void savePaymentSucceededEvent(PaymentSucceededEvent event) {
        saveOutboxEvent(
                event.getEventId(),
                event.getOrderId(),
                "PAYMENT_SUCCEEDED",
                KafkaTopicConfig.PAYMENT_SUCCEEDED_TOPIC,
                event
        );
    }

    public void savePaymentFailedEvent(PaymentFailedEvent event) {
        saveOutboxEvent(
                event.getEventId(),
                event.getOrderId(),
                "PAYMENT_FAILED",
                KafkaTopicConfig.PAYMENT_FAILED_TOPIC,
                event
        );
    }

    @Transactional
    public void markAsPublished(UUID eventId) {
        PaymentOutboxEvent event = outboxRepository.findById(eventId).orElseThrow();
        event.setStatus(OutboxStatus.PUBLISHED);
        event.setPublishedAt(LocalDateTime.now());
        outboxRepository.save(event);
    }

    @Transactional
    public void recordPublishFailure(UUID eventId) {
        PaymentOutboxEvent event = outboxRepository.findById(eventId).orElseThrow();
        int nextRetryCount = event.getRetryCount() + 1;
        event.setRetryCount(nextRetryCount);
        if (nextRetryCount >= MAX_RETRIES) {
            event.setStatus(OutboxStatus.FAILED);
        }
        outboxRepository.save(event);
    }

    private void saveOutboxEvent(
            String eventId,
            String orderId,
            String eventType,
            String topic,
            Object event) {
        try {
            String payload = objectMapper.writeValueAsString(event);

            PaymentOutboxEvent outboxEvent = PaymentOutboxEvent.builder()
                    .id(UUID.fromString(eventId))
                    .aggregateType("PAYMENT")
                    .aggregateId(orderId)
                    .eventType(eventType)
                    .topic(topic)
                    .payload(payload)
                    .status(OutboxStatus.PENDING)
                    .createdAt(LocalDateTime.now())
                    .retryCount(0)
                    .build();

            outboxRepository.save(outboxEvent);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize " + eventType, e);
        }
    }
}
