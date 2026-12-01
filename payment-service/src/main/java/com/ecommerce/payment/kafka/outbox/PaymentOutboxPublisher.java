package com.ecommerce.payment.kafka.outbox;

import com.ecommerce.payment.entity.PaymentOutboxEvent;
import com.ecommerce.payment.enums.OutboxStatus;
import com.ecommerce.payment.kafka.PaymentEventProducer;
import com.ecommerce.payment.repository.PaymentOutboxRepository;
import com.ecommerce.payment.service.PaymentOutboxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentOutboxPublisher {

    private final PaymentOutboxRepository outboxRepository;
    private final PaymentEventProducer eventProducer;
    private final PaymentOutboxService outboxService;

    @Scheduled(fixedDelay = 5000)
    public void publishPendingEvents() {
        List<PaymentOutboxEvent> events =
                outboxRepository.findTop100ByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);

        for (PaymentOutboxEvent event : events) {
            try {
                eventProducer.sendEvent(
                                event.getTopic(),
                                event.getAggregateId(),
                                event.getPayload()
                        )
                        .whenComplete((result, exception) -> {
                            if (exception == null) {
                                outboxService.markAsPublished(event.getId());
                                log.info("Payment outbox event published: id={}, topic={}",
                                        event.getId(), event.getTopic());
                            } else {
                                outboxService.recordPublishFailure(event.getId());
                                log.error("Failed to publish payment outbox event: id={}",
                                        event.getId(), exception);
                            }
                        });
            } catch (Exception ex) {
                outboxService.recordPublishFailure(event.getId());
                log.error("Error publishing payment outbox event: id={}", event.getId(), ex);
            }
        }
    }
}
