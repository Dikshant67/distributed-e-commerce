package com.ecommerce.order.client;

import com.ecommerce.order.dto.PaymentResponse;
import com.ecommerce.order.exception.PaymentProcessingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PaymentRestClientTest {

    private MockRestServiceServer mockServer;
    private PaymentRestClient paymentRestClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8084");
        mockServer = MockRestServiceServer.bindTo(builder).build();
        paymentRestClient = new PaymentRestClient(builder.build());
    }

    @Test
    void createPayment_postsRequestAndParsesResponse() {
        mockServer.expect(requestTo("http://localhost:8084/api/payments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.orderId").value("ORD-101"))
                .andExpect(jsonPath("$.amount").value(1999.00))
                .andExpect(jsonPath("$.paymentMethod").value("CARD"))
                .andRespond(withSuccess("""
                        {
                          "paymentId": 10,
                          "orderId": "ORD-101",
                          "amount": 1999.00,
                          "paymentStatus": "PENDING",
                          "transactionId": "order_rzp_123"
                        }
                        """, MediaType.APPLICATION_JSON));

        PaymentResponse response = paymentRestClient.createPayment("ORD-101", new BigDecimal("1999.00"), "CARD");

        assertThat(response.getPaymentId()).isEqualTo(10L);
        assertThat(response.getTransactionId()).isEqualTo("order_rzp_123");
        assertThat(response.getPaymentStatus()).isEqualTo("PENDING");
        mockServer.verify();
    }

    @Test
    void createPayment_throwsPaymentProcessingExceptionOnServerError() {
        mockServer.expect(requestTo("http://localhost:8084/api/payments"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() ->
                paymentRestClient.createPayment("ORD-101", new BigDecimal("1999.00"), "CARD"))
                .isInstanceOf(PaymentProcessingException.class);

        mockServer.verify();
    }

    @Test
    void refundPayment_postsToRefundEndpoint() {
        mockServer.expect(requestTo("http://localhost:8084/api/payments/order/ORD-101/refund"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "paymentId": 10,
                          "orderId": "ORD-101",
                          "amount": 1999.00,
                          "paymentStatus": "REFUNDED",
                          "transactionId": "order_rzp_123"
                        }
                        """, MediaType.APPLICATION_JSON));

        PaymentResponse response = paymentRestClient.refundPayment("ORD-101");

        assertThat(response.getPaymentStatus()).isEqualTo("REFUNDED");
        mockServer.verify();
    }
}
