package com.ecommerce.payment.service;

import com.ecommerce.payment.DTO.GatewayOrderResponse;
import com.ecommerce.payment.DTO.PaymentRequest;
import com.ecommerce.payment.DTO.PaymentResponse;
import com.ecommerce.payment.entity.Payment;
import com.ecommerce.payment.enums.PaymentMethod;
import com.ecommerce.payment.enums.PaymentStatus;
import com.ecommerce.payment.exception.PaymentNotFoundException;
import com.ecommerce.payment.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceImplTest {

    @Mock
    private PaymentRepository paymentRepo;

    @Mock
    private PaymentGateway paymentGateway;

    private PaymentServiceImpl paymentService;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentServiceImpl(paymentRepo, paymentGateway);
    }

    @Test
    void createPayment_createsRazorpayOrderAndSavesPendingPayment() {
        PaymentRequest request = new PaymentRequest("ORD-101", new BigDecimal("2499.00"), PaymentMethod.CARD);
        when(paymentRepo.findFirstByOrderIdAndPaymentStatusIn(eq("ORD-101"), any()))
                .thenReturn(Optional.empty());
        when(paymentGateway.createOrder("ORD-101", new BigDecimal("2499.00")))
                .thenReturn(new GatewayOrderResponse("order_rzp_123", "INR", new BigDecimal("2499.00"), "created", "RAZORPAY"));
        when(paymentRepo.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            p.setId(1L);
            return p;
        });

        PaymentResponse response = paymentService.createPayment(request);

        assertThat(response.getPaymentId()).isEqualTo(1L);
        assertThat(response.getOrderId()).isEqualTo("ORD-101");
        assertThat(response.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(response.getTransactionId()).isEqualTo("order_rzp_123");
    }

    @Test
    void createPayment_isIdempotentWhenActivePaymentExists() {
        Payment existing = Payment.builder()
                .id(7L)
                .orderId("ORD-101")
                .amount(new BigDecimal("2499.00"))
                .paymentMethod(PaymentMethod.UPI)
                .paymentStatus(PaymentStatus.PENDING)
                .transactionId("order_rzp_existing")
                .build();
        when(paymentRepo.findFirstByOrderIdAndPaymentStatusIn(eq("ORD-101"), any()))
                .thenReturn(Optional.of(existing));

        PaymentResponse response = paymentService.createPayment(
                new PaymentRequest("ORD-101", new BigDecimal("2499.00"), PaymentMethod.UPI));

        assertThat(response.getPaymentId()).isEqualTo(7L);
        assertThat(response.getTransactionId()).isEqualTo("order_rzp_existing");
        verifyNoInteractions(paymentGateway);
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void createPayment_generatesLocalTransactionIdForCod() {
        PaymentRequest request = new PaymentRequest("ORD-102", new BigDecimal("500.00"), PaymentMethod.COD);
        when(paymentRepo.findFirstByOrderIdAndPaymentStatusIn(eq("ORD-102"), any()))
                .thenReturn(Optional.empty());
        when(paymentRepo.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentResponse response = paymentService.createPayment(request);

        assertThat(response.getTransactionId()).startsWith("txn-");
        verifyNoInteractions(paymentGateway);
    }

    @Test
    void refundPayment_refundsCapturedPaymentAndMarksRefunded() {
        Payment captured = Payment.builder()
                .id(10L)
                .orderId("ORD-101")
                .amount(new BigDecimal("2499.00"))
                .paymentMethod(PaymentMethod.CARD)
                .paymentStatus(PaymentStatus.SUCCESS)
                .transactionId("order_rzp_123")
                .gatewayPaymentId("pay_rzp_456")
                .build();
        when(paymentRepo.findByOrderId("ORD-101")).thenReturn(Optional.of(List.of(captured)));
        when(paymentRepo.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentResponse response = paymentService.refundPayment("ORD-101");

        verify(paymentGateway).refundPayment("pay_rzp_456", new BigDecimal("2499.00"));
        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepo).save(captor.capture());
        assertThat(captor.getValue().getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(response.getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void refundPayment_isIdempotentWhenAlreadyRefunded() {
        Payment refunded = Payment.builder()
                .id(10L)
                .orderId("ORD-101")
                .amount(new BigDecimal("2499.00"))
                .paymentMethod(PaymentMethod.CARD)
                .paymentStatus(PaymentStatus.REFUNDED)
                .transactionId("order_rzp_123")
                .build();
        when(paymentRepo.findByOrderId("ORD-101")).thenReturn(Optional.of(List.of(refunded)));

        PaymentResponse response = paymentService.refundPayment("ORD-101");

        assertThat(response.getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
        verifyNoInteractions(paymentGateway);
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void refundPayment_throwsConflictWhenNotCaptured() {
        Payment pending = Payment.builder()
                .id(10L)
                .orderId("ORD-101")
                .amount(new BigDecimal("2499.00"))
                .paymentMethod(PaymentMethod.CARD)
                .paymentStatus(PaymentStatus.PENDING)
                .transactionId("order_rzp_123")
                .build();
        when(paymentRepo.findByOrderId("ORD-101")).thenReturn(Optional.of(List.of(pending)));

        assertThatThrownBy(() -> paymentService.refundPayment("ORD-101"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void refundPayment_throwsNotFoundWhenOrderHasNoPayments() {
        when(paymentRepo.findByOrderId("MISSING")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> paymentService.refundPayment("MISSING"))
                .isInstanceOf(PaymentNotFoundException.class);
    }
}
