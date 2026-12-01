package com.ecommerce.payment.service;

import com.ecommerce.payment.entity.Payment;
import com.ecommerce.payment.entity.ProcessedWebhookEvent;
import com.ecommerce.payment.enums.PaymentMethod;
import com.ecommerce.payment.enums.PaymentStatus;
import com.ecommerce.payment.event.PaymentFailedEvent;
import com.ecommerce.payment.event.PaymentSucceededEvent;
import com.ecommerce.payment.repository.PaymentRepository;
import com.ecommerce.payment.repository.ProcessedWebhookEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RazorpayWebhookServiceTest {

    @Mock
    private PaymentRepository paymentRepo;

    @Mock
    private PaymentOutboxService outboxService;

    @Mock
    private ProcessedWebhookEventRepository processedWebhookRepo;

    @Mock
    private WebhookSignatureVerifier signatureVerifier;

    private RazorpayWebhookService webhookService;

    @BeforeEach
    void setUp() {
        webhookService = new RazorpayWebhookService(
                paymentRepo,
                outboxService,
                processedWebhookRepo,
                signatureVerifier
        );
    }

    @Test
    void processWebhook_paymentCaptured_updatesPaymentSavesOutboxAndRecordsEvent() {
        String payload = """
                {
                  "event": "payment.captured",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_rzp_999",
                        "order_id": "order_rzp_123"
                      }
                    }
                  }
                }
                """;
        Payment payment = Payment.builder()
                .id(42L)
                .orderId("ORD-101")
                .amount(new BigDecimal("1999.00"))
                .paymentMethod(PaymentMethod.CARD)
                .paymentStatus(PaymentStatus.PENDING)
                .transactionId("order_rzp_123")
                .build();

        when(processedWebhookRepo.existsByWebhookEventId("evt_1")).thenReturn(false);
        when(paymentRepo.findByTransactionId("order_rzp_123")).thenReturn(Optional.of(payment));

        webhookService.processWebhook("valid-sig", "evt_1", payload);

        verify(signatureVerifier).verifySignature("valid-sig", payload);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(payment.getGatewayPaymentId()).isEqualTo("pay_rzp_999");
        verify(paymentRepo).save(payment);

        ArgumentCaptor<PaymentSucceededEvent> eventCaptor = ArgumentCaptor.forClass(PaymentSucceededEvent.class);
        verify(outboxService).savePaymentSucceededEvent(eventCaptor.capture());
        PaymentSucceededEvent published = eventCaptor.getValue();
        assertThat(published.getOrderId()).isEqualTo("ORD-101");
        assertThat(published.getPaymentId()).isEqualTo("42");
        assertThat(published.getGatewayPaymentId()).isEqualTo("pay_rzp_999");
        assertThat(published.getAmount()).isEqualByComparingTo("1999.00");

        ArgumentCaptor<ProcessedWebhookEvent> dedupCaptor = ArgumentCaptor.forClass(ProcessedWebhookEvent.class);
        verify(processedWebhookRepo).save(dedupCaptor.capture());
        assertThat(dedupCaptor.getValue().getWebhookEventId()).isEqualTo("evt_1");
        assertThat(dedupCaptor.getValue().getEventType()).isEqualTo("payment.captured");
    }

    @Test
    void processWebhook_paymentFailed_updatesPaymentSavesFailedOutbox() {
        String payload = """
                {
                  "event": "payment.failed",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_rzp_fail",
                        "order_id": "order_rzp_124",
                        "error_description": "Insufficient funds"
                      }
                    }
                  }
                }
                """;
        Payment payment = Payment.builder()
                .id(43L)
                .orderId("ORD-102")
                .amount(new BigDecimal("999.00"))
                .paymentMethod(PaymentMethod.UPI)
                .paymentStatus(PaymentStatus.PENDING)
                .transactionId("order_rzp_124")
                .build();

        when(processedWebhookRepo.existsByWebhookEventId("payment.failed:order_rzp_124:pay_rzp_fail"))
                .thenReturn(false);
        when(paymentRepo.findByTransactionId("order_rzp_124")).thenReturn(Optional.of(payment));

        webhookService.processWebhook("valid-sig", null, payload);

        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.FAILED);
        verify(paymentRepo).save(payment);

        ArgumentCaptor<PaymentFailedEvent> eventCaptor = ArgumentCaptor.forClass(PaymentFailedEvent.class);
        verify(outboxService).savePaymentFailedEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getOrderId()).isEqualTo("ORD-102");
        assertThat(eventCaptor.getValue().getFailureReason()).isEqualTo("Insufficient funds");
        verify(processedWebhookRepo).save(any(ProcessedWebhookEvent.class));
    }

    @Test
    void processWebhook_ignoresDuplicateWebhookEvent() {
        String payload = """
                {
                  "event": "payment.captured",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_rzp_999",
                        "order_id": "order_rzp_123"
                      }
                    }
                  }
                }
                """;
        when(processedWebhookRepo.existsByWebhookEventId("evt_dup")).thenReturn(true);

        webhookService.processWebhook("valid-sig", "evt_dup", payload);

        verifyNoInteractions(paymentRepo, outboxService);
        verify(processedWebhookRepo, never()).save(any());
    }

    @Test
    void processWebhook_rejectsInvalidSignature() {
        doThrow(new SecurityException("Invalid razorpay webhook signature"))
                .when(signatureVerifier).verifySignature("bad-sig", "{}");

        assertThatThrownBy(() -> webhookService.processWebhook("bad-sig", "evt_bad", "{}"))
                .isInstanceOf(SecurityException.class);

        verifyNoInteractions(processedWebhookRepo, paymentRepo, outboxService);
    }
}
