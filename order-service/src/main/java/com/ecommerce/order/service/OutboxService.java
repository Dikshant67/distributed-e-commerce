package com.ecommerce.order.service;

import com.ecommerce.order.config.KafkaTopicConfig;
import com.ecommerce.order.constant.OutboxStatus;
import com.ecommerce.order.entity.OutboxEvent;
import com.ecommerce.order.event.OrderCancelledEvent;
import com.ecommerce.order.event.OrderConfirmedEvent;
import com.ecommerce.order.event.OrderPlacedEvent;
import com.ecommerce.order.repository.OutboxEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OutboxService {

    private static final int MAX_RETRIES = 5;

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public void saveOrderPlacedEvent(OrderPlacedEvent event) {
        saveOutboxEvent(
                event.getEventId(),
                event.getOrderId(),
                "ORDER_PLACED",
                KafkaTopicConfig.ORDER_EVENT_TOPIC,
                event
        );
    }

    public void saveOrderConfirmedEvent(OrderConfirmedEvent event) {
        saveOutboxEvent(
                event.getEventId(),
                event.getOrderId(),
                "ORDER_CONFIRMED",
                KafkaTopicConfig.ORDER_CONFIRMED_TOPIC,
                event
        );
    }

    public void saveOrderCancelledEvent(OrderCancelledEvent event) {
        saveOutboxEvent(
                event.getEventId(),
                event.getOrderId(),
                "ORDER_CANCELLED",
                KafkaTopicConfig.ORDER_CANCELLED_TOPIC,
                event
        );
    }

    @Transactional
    public void markAsPublished(UUID eventId) {
        OutboxEvent event = outboxEventRepository.findById(eventId).orElseThrow();
        event.setStatus(OutboxStatus.PUBLISHED);
        event.setPublishedAt(LocalDateTime.now());
        outboxEventRepository.save(event);
    }

    @Transactional
    public void recordPublishFailure(UUID eventId) {
        OutboxEvent event = outboxEventRepository.findById(eventId).orElseThrow();
        int nextRetryCount = event.getRetryCount() + 1;
        event.setRetryCount(nextRetryCount);
        if (nextRetryCount >= MAX_RETRIES) {
            event.setStatus(OutboxStatus.FAILED);
        }
        outboxEventRepository.save(event);
    }

    private void saveOutboxEvent(
            String eventId,
            String orderId,
            String eventType,
            String topic,
            Object event) {
        try {
            String payload = objectMapper.writeValueAsString(event);

            OutboxEvent outboxEvent = OutboxEvent.builder()
                    .id(UUID.fromString(eventId))
                    .aggregateType("ORDER")
                    .aggregateId(orderId)
                    .eventType(eventType)
                    .topic(topic)
                    .payload(payload)
                    .status(OutboxStatus.PENDING)
                    .createdAt(LocalDateTime.now())
                    .retryCount(0)
                    .build();

            outboxEventRepository.save(outboxEvent);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize " + eventType, e);
        }
    }
}
