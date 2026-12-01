package com.ecommerce.payment.service;

import com.ecommerce.payment.config.KafkaTopicConfig;
import com.ecommerce.payment.entity.PaymentOutboxEvent;
import com.ecommerce.payment.enums.OutboxStatus;
import com.ecommerce.payment.event.PaymentFailedEvent;
import com.ecommerce.payment.event.PaymentSucceededEvent;
import com.ecommerce.payment.repository.PaymentOutboxRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentOutboxServiceTest {

    @Mock
    private PaymentOutboxRepository outboxRepository;

    private PaymentOutboxService outboxService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        outboxService = new PaymentOutboxService(outboxRepository, objectMapper);
    }

    @Test
    void savePaymentSucceededEvent_persistsPendingOutboxRecord() {
        UUID eventId = UUID.randomUUID();
        PaymentSucceededEvent event = PaymentSucceededEvent.builder()
                .eventId(eventId.toString())
                .orderId("ORD-101")
                .paymentId("10")
                .gatewayPaymentId("pay_rzp_1")
                .amount(new BigDecimal("1999.00"))
                .occurredAt(LocalDateTime.now())
                .build();

        outboxService.savePaymentSucceededEvent(event);

        ArgumentCaptor<PaymentOutboxEvent> captor = ArgumentCaptor.forClass(PaymentOutboxEvent.class);
        verify(outboxRepository).save(captor.capture());

        PaymentOutboxEvent saved = captor.getValue();
        assertThat(saved.getId()).isEqualTo(eventId);
        assertThat(saved.getAggregateId()).isEqualTo("ORD-101");
        assertThat(saved.getEventType()).isEqualTo("PAYMENT_SUCCEEDED");
        assertThat(saved.getTopic()).isEqualTo(KafkaTopicConfig.PAYMENT_SUCCEEDED_TOPIC);
        assertThat(saved.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(saved.getPayload()).contains("ORD-101", "pay_rzp_1");
    }

    @Test
    void savePaymentFailedEvent_persistsPendingOutboxRecord() {
        UUID eventId = UUID.randomUUID();
        PaymentFailedEvent event = PaymentFailedEvent.builder()
                .eventId(eventId.toString())
                .orderId("ORD-102")
                .paymentId("11")
                .failureReason("Card declined")
                .occurredAt(LocalDateTime.now())
                .build();

        outboxService.savePaymentFailedEvent(event);

        ArgumentCaptor<PaymentOutboxEvent> captor = ArgumentCaptor.forClass(PaymentOutboxEvent.class);
        verify(outboxRepository).save(captor.capture());

        PaymentOutboxEvent saved = captor.getValue();
        assertThat(saved.getTopic()).isEqualTo(KafkaTopicConfig.PAYMENT_FAILED_TOPIC);
        assertThat(saved.getEventType()).isEqualTo("PAYMENT_FAILED");
        assertThat(saved.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(saved.getPayload()).contains("Card declined");
    }

    @Test
    void markAsPublished_updatesStatusAndTimestamp() {
        UUID id = UUID.randomUUID();
        PaymentOutboxEvent outboxEvent = PaymentOutboxEvent.builder()
                .id(id)
                .status(OutboxStatus.PENDING)
                .build();
        when(outboxRepository.findById(id)).thenReturn(Optional.of(outboxEvent));

        outboxService.markAsPublished(id);

        assertThat(outboxEvent.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(outboxEvent.getPublishedAt()).isNotNull();
        verify(outboxRepository).save(outboxEvent);
    }

    @Test
    void recordPublishFailure_marksFailedAfterMaxRetries() {
        UUID id = UUID.randomUUID();
        PaymentOutboxEvent outboxEvent = PaymentOutboxEvent.builder()
                .id(id)
                .status(OutboxStatus.PENDING)
                .retryCount(4)
                .build();
        when(outboxRepository.findById(id)).thenReturn(Optional.of(outboxEvent));

        outboxService.recordPublishFailure(id);

        assertThat(outboxEvent.getRetryCount()).isEqualTo(5);
        assertThat(outboxEvent.getStatus()).isEqualTo(OutboxStatus.FAILED);
        verify(outboxRepository).save(outboxEvent);
    }
}
