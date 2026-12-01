package com.ecommerce.order.kafka.outbox;

import com.ecommerce.order.config.KafkaTopicConfig;
import com.ecommerce.order.constant.OutboxStatus;
import com.ecommerce.order.entity.OutboxEvent;
import com.ecommerce.order.repository.OutboxEventRepository;
import com.ecommerce.order.service.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Mock
    private OutboxService outboxService;

    private OutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new OutboxPublisher(outboxEventRepository, kafkaTemplate, outboxService);
    }

    @Test
    void publishEvents_usesConfiguredTopicAndMarksPublished() {
        UUID id = UUID.randomUUID();
        OutboxEvent event = OutboxEvent.builder()
                .id(id)
                .aggregateId("ORD-101")
                .topic(KafkaTopicConfig.ORDER_CONFIRMED_TOPIC)
                .payload("{\"orderId\":\"ORD-101\"}")
                .status(OutboxStatus.PENDING)
                .build();

        when(outboxEventRepository.findTop100ByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING))
                .thenReturn(List.of(event));
        when(kafkaTemplate.send(KafkaTopicConfig.ORDER_CONFIRMED_TOPIC, "ORD-101", "{\"orderId\":\"ORD-101\"}"))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        publisher.publishEvents();

        verify(outboxService).markAsPublished(id);
        verify(outboxService, never()).recordPublishFailure(any());
    }

    @Test
    void publishEvents_recordsFailureOnKafkaError() {
        UUID id = UUID.randomUUID();
        OutboxEvent event = OutboxEvent.builder()
                .id(id)
                .aggregateId("ORD-102")
                .topic(KafkaTopicConfig.ORDER_CANCELLED_TOPIC)
                .payload("{\"orderId\":\"ORD-102\"}")
                .status(OutboxStatus.PENDING)
                .build();

        when(outboxEventRepository.findTop100ByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING))
                .thenReturn(List.of(event));
        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("Broker unavailable"));
        when(kafkaTemplate.send(KafkaTopicConfig.ORDER_CANCELLED_TOPIC, "ORD-102", "{\"orderId\":\"ORD-102\"}"))
                .thenReturn(failed);

        publisher.publishEvents();

        verify(outboxService).recordPublishFailure(id);
        verify(outboxService, never()).markAsPublished(any());
    }
}
