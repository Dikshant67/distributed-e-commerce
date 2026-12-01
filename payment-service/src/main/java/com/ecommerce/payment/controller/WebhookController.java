package com.ecommerce.payment.controller;

import com.ecommerce.payment.service.RazorpayWebhookService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payment")
@RequiredArgsConstructor
public class WebhookController {

    private final RazorpayWebhookService webhookService;

    @PostMapping("/webhook/razorpay")
    public ResponseEntity<Void> handleWebhook(
            @RequestHeader("X-Razorpay-Signature") String signature,
            @RequestHeader(value = "X-Razorpay-Event-Id", required = false) String webhookEventId,
            @RequestBody String payload) {
        webhookService.processWebhook(signature, webhookEventId, payload);
        return ResponseEntity.ok().build();
    }
}
