package com.ecommerce.order.kafka.outbox;

import com.ecommerce.order.config.KafkaTopicConfig;
import com.ecommerce.order.constant.OutboxStatus;
import com.ecommerce.order.entity.OutboxEvent;
import com.ecommerce.order.repository.OutboxEventRepository;
import com.ecommerce.order.service.OutboxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxPublisher {

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxService outboxService;

    @Scheduled(fixedDelay = 5000)
    public void publishEvents() {
        List<OutboxEvent> events =
                outboxEventRepository.findTop100ByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);

        for (OutboxEvent event : events) {
            String topic = (event.getTopic() != null && !event.getTopic().isBlank())
                    ? event.getTopic()
                    : KafkaTopicConfig.ORDER_EVENT_TOPIC;

            try {
                kafkaTemplate
                        .send(topic, event.getAggregateId(), event.getPayload())
                        .whenComplete((result, exception) -> {
                            if (exception == null) {
                                outboxService.markAsPublished(event.getId());
                                log.info("Order outbox event published: id={}, topic={}",
                                        event.getId(), topic);
                            } else {
                                outboxService.recordPublishFailure(event.getId());
                                log.error("Failed to publish order outbox event: id={}, topic={}",
                                        event.getId(), topic, exception);
                            }
                        });
            } catch (Exception e) {
                outboxService.recordPublishFailure(event.getId());
                log.error("Error publishing order outbox event {}", event.getId(), e);
            }
        }
    }
}
