package com.ecommerce.payment.service;

public interface WebhookSignatureVerifier {

    void verifySignature(String signature, String payload);
}
