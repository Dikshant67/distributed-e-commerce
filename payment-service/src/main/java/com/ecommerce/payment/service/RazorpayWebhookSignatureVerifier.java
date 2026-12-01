package com.ecommerce.payment.service;

import com.razorpay.Utils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class RazorpayWebhookSignatureVerifier implements WebhookSignatureVerifier {

    @Value("${razorpay.webhook-secret}")
    private String webhookSecret;

    @Override
    public void verifySignature(String signature, String payload) {
        try {
            Utils.verifyWebhookSignature(payload, signature, webhookSecret);
        } catch (Exception e) {
            log.error("Invalid Razorpay webhook signature");
            throw new SecurityException("Invalid razorpay webhook signature", e);
        }
    }
}
