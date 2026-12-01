package com.ecommerce.payment.service;

import com.ecommerce.payment.entity.Payment;
import com.ecommerce.payment.entity.ProcessedWebhookEvent;
import com.ecommerce.payment.enums.PaymentStatus;
import com.ecommerce.payment.event.PaymentFailedEvent;
import com.ecommerce.payment.event.PaymentSucceededEvent;
import com.ecommerce.payment.exception.PaymentNotFoundException;
import com.ecommerce.payment.repository.PaymentRepository;
import com.ecommerce.payment.repository.ProcessedWebhookEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONObject;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class RazorpayWebhookService {

    private final PaymentRepository paymentRepo;
    private final PaymentOutboxService outboxService;
    private final ProcessedWebhookEventRepository processedWebhookRepo;
    private final WebhookSignatureVerifier signatureVerifier;

    public void processWebhook(String signature, String payload) {
        processWebhook(signature, null, payload);
    }

    @Transactional
    public void processWebhook(String signature, String webhookEventId, String payload) {
        signatureVerifier.verifySignature(signature, payload);

        JSONObject event = new JSONObject(payload);
        String eventType = event.getString("event");
        log.info("Received Razorpay webhook eventType={}", eventType);

        if (!"payment.captured".equals(eventType) && !"payment.failed".equals(eventType)) {
            log.warn("Unhandled Razorpay webhook eventType={}", eventType);
            return;
        }

        JSONObject paymentEntity = extractPaymentEntity(event);
        String razorpayOrderId = paymentEntity.getString("order_id");
        String razorpayPaymentId = paymentEntity.optString("id", "");

        String dedupKey = resolveDeduplicationKey(webhookEventId, eventType, razorpayOrderId, razorpayPaymentId);
        if (processedWebhookRepo.existsByWebhookEventId(dedupKey)) {
            log.info("Duplicate Razorpay webhook ignored: dedupKey={}", dedupKey);
            return;
        }

        if ("payment.captured".equals(eventType)) {
            handlePaymentSuccess(razorpayOrderId, razorpayPaymentId);
        } else {
            String reason = paymentEntity.optString("error_description", "Payment failed at Razorpay gateway");
            handlePaymentFailure(razorpayOrderId, reason);
        }

        processedWebhookRepo.save(
                ProcessedWebhookEvent.builder()
                        .webhookEventId(dedupKey)
                        .eventType(eventType)
                        .processedAt(LocalDateTime.now())
                        .build()
        );
    }

    private void handlePaymentSuccess(String razorpayOrderId, String razorpayPaymentId) {
        Payment payment = paymentRepo.findByTransactionId(razorpayOrderId)
                .orElseThrow(() -> new PaymentNotFoundException(
                        "Payment not found for Razorpay orderId: " + razorpayOrderId
                ));

        if (payment.getPaymentStatus() == PaymentStatus.SUCCESS
                || payment.getPaymentStatus() == PaymentStatus.REFUNDED) {
            log.info("Payment already finalized as {} for orderId={}",
                    payment.getPaymentStatus(), payment.getOrderId());
            return;
        }

        payment.setPaymentStatus(PaymentStatus.SUCCESS);
        payment.setGatewayPaymentId(razorpayPaymentId);
        paymentRepo.save(payment);

        PaymentSucceededEvent event = PaymentSucceededEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .orderId(payment.getOrderId())
                .paymentId(String.valueOf(payment.getId()))
                .gatewayPaymentId(razorpayPaymentId)
                .amount(payment.getAmount())
                .occurredAt(LocalDateTime.now())
                .build();

        outboxService.savePaymentSucceededEvent(event);
        log.info("Saved SUCCESS payment and PaymentSucceededEvent to outbox for orderId={}", payment.getOrderId());
    }

    private void handlePaymentFailure(String razorpayOrderId, String failureReason) {
        Payment payment = paymentRepo.findByTransactionId(razorpayOrderId)
                .orElseThrow(() -> new PaymentNotFoundException(
                        "Payment not found for Razorpay orderId: " + razorpayOrderId
                ));

        if (payment.getPaymentStatus() == PaymentStatus.FAILED) {
            log.info("Payment already marked FAILED for orderId={}", payment.getOrderId());
            return;
        }

        payment.setPaymentStatus(PaymentStatus.FAILED);
        paymentRepo.save(payment);

        PaymentFailedEvent event = PaymentFailedEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .orderId(payment.getOrderId())
                .paymentId(String.valueOf(payment.getId()))
                .failureReason(failureReason)
                .occurredAt(LocalDateTime.now())
                .build();

        outboxService.savePaymentFailedEvent(event);
        log.info("Saved FAILED payment and PaymentFailedEvent to outbox for orderId={}", payment.getOrderId());
    }

    private JSONObject extractPaymentEntity(JSONObject event) {
        return event.getJSONObject("payload")
                .getJSONObject("payment")
                .getJSONObject("entity");
    }

    private String resolveDeduplicationKey(
            String webhookEventId,
            String eventType,
            String razorpayOrderId,
            String razorpayPaymentId) {
        if (webhookEventId != null && !webhookEventId.isBlank()) {
            return webhookEventId.trim();
        }
        return eventType + ":" + razorpayOrderId + ":" + razorpayPaymentId;
    }
}
