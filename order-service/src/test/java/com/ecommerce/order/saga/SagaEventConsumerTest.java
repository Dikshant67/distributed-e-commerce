package com.ecommerce.order.saga;

import com.ecommerce.order.event.PaymentFailedEvent;
import com.ecommerce.order.event.PaymentSucceededEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class SagaEventConsumerTest {

    @Mock
    private OrderSagaOrchestrator orchestrator;

    private SagaEventConsumer consumer;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        consumer = new SagaEventConsumer(orchestrator, objectMapper);
    }

    @Test
    void handlePaymentSuccess_deserializesAndInvokesOrchestrator() {
        String payload = """
                {
                  "eventId": "evt-1",
                  "orderId": "ORD-101",
                  "paymentId": "10",
                  "gatewayPaymentId": "pay_123",
                  "amount": 1999.00,
                  "occurredAt": "2026-12-01T12:00:00"
                }
                """;

        consumer.handlePaymentSuccess(payload);

        ArgumentCaptor<PaymentSucceededEvent> captor = ArgumentCaptor.forClass(PaymentSucceededEvent.class);
        verify(orchestrator).handlePaymentSuccess(captor.capture());
        assertThat(captor.getValue().getOrderId()).isEqualTo("ORD-101");
        assertThat(captor.getValue().getGatewayPaymentId()).isEqualTo("pay_123");
    }

    @Test
    void handlePaymentFailure_deserializesAndInvokesOrchestrator() {
        String payload = """
                {
                  "eventId": "evt-2",
                  "orderId": "ORD-102",
                  "paymentId": "11",
                  "failureReason": "Insufficient funds",
                  "occurredAt": "2026-12-01T12:05:00"
                }
                """;

        consumer.handlePaymentFailure(payload);

        ArgumentCaptor<PaymentFailedEvent> captor = ArgumentCaptor.forClass(PaymentFailedEvent.class);
        verify(orchestrator).handlePaymentFailure(captor.capture());
        assertThat(captor.getValue().getOrderId()).isEqualTo("ORD-102");
        assertThat(captor.getValue().getFailureReason()).isEqualTo("Insufficient funds");
    }
}
