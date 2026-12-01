package com.ecommerce.payment.service;

import com.ecommerce.payment.DTO.GatewayOrderResponse;
import com.ecommerce.payment.DTO.PaymentRequest;
import com.ecommerce.payment.DTO.PaymentResponse;
import com.ecommerce.payment.DTO.PaymentStatusUpdateRequest;
import com.ecommerce.payment.entity.Payment;
import com.ecommerce.payment.enums.PaymentMethod;
import com.ecommerce.payment.enums.PaymentStatus;
import com.ecommerce.payment.exception.PaymentNotFoundException;
import com.ecommerce.payment.repository.PaymentRepository;
import com.ecommerce.payment.util.TransactionIdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentServiceImpl implements PaymentService {

    private final PaymentRepository paymentRepo;
    private final PaymentGateway paymentGateway;

    @Override
    @Transactional
    public PaymentResponse createPayment(PaymentRequest request) {
        Optional<Payment> existingActive = paymentRepo.findFirstByOrderIdAndPaymentStatusIn(
                request.getOrderId(),
                List.of(PaymentStatus.PENDING, PaymentStatus.SUCCESS)
        );
        if (existingActive.isPresent()) {
            log.info("Returning existing active payment for orderId={}", request.getOrderId());
            return mapToResponse(existingActive.get());
        }

        String transactionId;
        if (request.getPaymentMethod() == PaymentMethod.COD) {
            transactionId = TransactionIdGenerator.generate();
        } else {
            GatewayOrderResponse gatewayOrder = paymentGateway.createOrder(
                    request.getOrderId(),
                    request.getAmount()
            );
            transactionId = gatewayOrder.getGatewayOrderId();
        }

        Payment payment = Payment.builder()
                .orderId(request.getOrderId())
                .amount(request.getAmount())
                .paymentMethod(request.getPaymentMethod())
                .paymentStatus(PaymentStatus.PENDING)
                .transactionId(transactionId)
                .build();

        Payment savedPayment = paymentRepo.save(payment);
        return mapToResponse(savedPayment);
    }

    @Override
    public List<PaymentResponse> getPaymentByOrderId(String orderId) {
        List<Payment> payments = paymentRepo.findByOrderId(orderId)
                .filter(list -> !list.isEmpty())
                .orElseThrow(() -> new PaymentNotFoundException(
                        "Payment not found for this orderId: " + orderId
                ));

        return payments.stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional
    public PaymentResponse updatePaymentStatus(Long paymentId, PaymentStatusUpdateRequest request) {
        Payment payment = paymentRepo.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found with id " + paymentId));
        payment.setPaymentStatus(request.getPaymentStatus());
        return mapToResponse(paymentRepo.save(payment));
    }

    @Override
    @Transactional
    public PaymentResponse refundPayment(String orderId) {
        List<Payment> payments = paymentRepo.findByOrderId(orderId)
                .filter(list -> !list.isEmpty())
                .orElseThrow(() -> new PaymentNotFoundException(
                        "Payment not found for orderId: " + orderId
                ));

        Optional<Payment> alreadyRefunded = payments.stream()
                .filter(p -> p.getPaymentStatus() == PaymentStatus.REFUNDED)
                .findFirst();
        if (alreadyRefunded.isPresent()) {
            log.info("Payment already refunded for orderId={}", orderId);
            return mapToResponse(alreadyRefunded.get());
        }

        Payment capturedPayment = payments.stream()
                .filter(p -> p.getPaymentStatus() == PaymentStatus.SUCCESS)
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Only captured (SUCCESS) payments can be refunded for orderId: " + orderId
                ));

        if (capturedPayment.getPaymentMethod() != PaymentMethod.COD
                && capturedPayment.getGatewayPaymentId() != null) {
            paymentGateway.refundPayment(
                    capturedPayment.getGatewayPaymentId(),
                    capturedPayment.getAmount()
            );
        }

        capturedPayment.setPaymentStatus(PaymentStatus.REFUNDED);
        Payment refunded = paymentRepo.save(capturedPayment);
        log.info("Payment refunded successfully for orderId={}", orderId);
        return mapToResponse(refunded);
    }

    private PaymentResponse mapToResponse(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getOrderId(),
                payment.getAmount(),
                payment.getPaymentStatus(),
                payment.getTransactionId()
        );
    }
}
