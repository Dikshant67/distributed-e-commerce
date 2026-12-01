package com.ecommerce.order.client;

import com.ecommerce.order.dto.PaymentRequest;
import com.ecommerce.order.dto.PaymentResponse;
import com.ecommerce.order.exception.PaymentProcessingException;
import com.ecommerce.order.exception.PaymentServiceUnavailableException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;

@Component
public class PaymentRestClient {

    private final RestClient restClient;

    public PaymentRestClient(@Qualifier("paymentRestClientBean") RestClient restClient) {
        this.restClient = restClient;
    }

    public PaymentResponse createPayment(String orderId, BigDecimal amount, String paymentMethod) {
        PaymentRequest payload = new PaymentRequest(orderId, amount, paymentMethod);
        try {
            return restClient.post()
                    .uri("/api/payments")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .onStatus(
                            HttpStatusCode::isError,
                            (request, response) -> {
                                throw new PaymentProcessingException(
                                        "Payment creation failed for orderId=" + orderId
                                                + " with status=" + response.getStatusCode()
                                );
                            }
                    )
                    .body(PaymentResponse.class);
        } catch (PaymentProcessingException e) {
            throw e;
        } catch (ResourceAccessException e) {
            throw new PaymentServiceUnavailableException(
                    "Payment service is unavailable",
                    e
            );
        }
    }

    public PaymentResponse refundPayment(String orderId) {
        try {
            return restClient.post()
                    .uri("/api/payments/order/{orderId}/refund", orderId)
                    .retrieve()
                    .onStatus(
                            HttpStatusCode::isError,
                            (request, response) -> {
                                throw new PaymentProcessingException(
                                        "Payment refund failed for orderId=" + orderId
                                                + " with status=" + response.getStatusCode()
                                );
                            }
                    )
                    .body(PaymentResponse.class);
        } catch (PaymentProcessingException e) {
            throw e;
        } catch (ResourceAccessException e) {
            throw new PaymentServiceUnavailableException(
                    "Payment service is unavailable",
                    e
            );
        }
    }
}
