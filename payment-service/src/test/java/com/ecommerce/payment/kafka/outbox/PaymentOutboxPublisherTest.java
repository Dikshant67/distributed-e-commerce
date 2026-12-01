package com.ecommerce.payment.kafka.outbox;

import com.ecommerce.payment.entity.PaymentOutboxEvent;
import com.ecommerce.payment.enums.OutboxStatus;
import com.ecommerce.payment.kafka.PaymentEventProducer;
import com.ecommerce.payment.repository.PaymentOutboxRepository;
import com.ecommerce.payment.service.PaymentOutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.SendResult;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentOutboxPublisherTest {

    @Mock
    private PaymentOutboxRepository outboxRepository;

    @Mock
    private PaymentEventProducer eventProducer;

    @Mock
    private PaymentOutboxService outboxService;

    private PaymentOutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new PaymentOutboxPublisher(outboxRepository, eventProducer, outboxService);
    }

    @Test
    void publishPendingEvents_marksPublishedWhenKafkaSendSucceeds() {
        UUID id = UUID.randomUUID();
        PaymentOutboxEvent event = PaymentOutboxEvent.builder()
                .id(id)
                .topic("payment-succeeded")
                .aggregateId("ORD-101")
                .payload("{\"orderId\":\"ORD-101\"}")
                .status(OutboxStatus.PENDING)
                .build();

        when(outboxRepository.findTop100ByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING))
                .thenReturn(List.of(event));
        when(eventProducer.sendEvent("payment-succeeded", "ORD-101", "{\"orderId\":\"ORD-101\"}"))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        publisher.publishPendingEvents();

        verify(outboxService).markAsPublished(id);
        verify(outboxService, never()).recordPublishFailure(any());
    }

    @Test
    void publishPendingEvents_recordsFailureWhenKafkaSendFails() {
        UUID id = UUID.randomUUID();
        PaymentOutboxEvent event = PaymentOutboxEvent.builder()
                .id(id)
                .topic("payment-failed")
                .aggregateId("ORD-102")
                .payload("{\"orderId\":\"ORD-102\"}")
                .status(OutboxStatus.PENDING)
                .build();

        when(outboxRepository.findTop100ByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING))
                .thenReturn(List.of(event));
        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("Kafka broker down"));
        when(eventProducer.sendEvent("payment-failed", "ORD-102", "{\"orderId\":\"ORD-102\"}"))
                .thenReturn(failed);

        publisher.publishPendingEvents();

        verify(outboxService).recordPublishFailure(id);
        verify(outboxService, never()).markAsPublished(any());
    }
}
