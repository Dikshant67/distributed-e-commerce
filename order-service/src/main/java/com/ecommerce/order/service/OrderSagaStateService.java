package com.ecommerce.order.service;

import com.ecommerce.order.constant.OrderStatus;
import com.ecommerce.order.constant.SagaStatus;
import com.ecommerce.order.constant.SagaStepStatus;
import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.dto.OrderResponse;
import com.ecommerce.order.entity.Order;
import com.ecommerce.order.entity.OrderSaga;
import com.ecommerce.order.entity.ProcessedSagaEvent;
import com.ecommerce.order.event.OrderCancelledEvent;
import com.ecommerce.order.event.OrderConfirmedEvent;
import com.ecommerce.order.event.PaymentFailedEvent;
import com.ecommerce.order.event.PaymentSucceededEvent;
import com.ecommerce.order.exception.ResourceNotFoundException;
import com.ecommerce.order.mapper.OrderMapper;
import com.ecommerce.order.repository.OrderRepository;
import com.ecommerce.order.repository.OrderSagaRepository;
import com.ecommerce.order.repository.ProcessedSagaEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Manages short local database transactions for Order, OrderSaga, OutboxEvent,
 * and ProcessedSagaEvent so remote HTTP calls never hold DB locks open.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderSagaStateService {

    private final OrderRepository orderRepository;
    private final OrderSagaRepository sagaRepository;
    private final ProcessedSagaEventRepository processedSagaEventRepository;
    private final OutboxService outboxService;
    private final OrderMapper orderMapper;

    @Transactional
    public Order createPendingOrderAndSaga(OrderRequest request) {
        String orderId = UUID.randomUUID().toString();

        Order order = orderMapper.toEntity(request);
        order.setOrderNumber(orderId);
        order.setOrderStatus(OrderStatus.PENDING);
        Order savedOrder = orderRepository.save(order);

        OrderSaga saga = OrderSaga.builder()
                .orderId(orderId)
                .status(SagaStatus.STARTED)
                .inventoryReservationStatus(SagaStepStatus.PENDING)
                .paymentStatus(SagaStepStatus.NOT_STARTED)
                .inventoryCompensationStatus(SagaStepStatus.NOT_REQUIRED)
                .refundStatus(SagaStepStatus.NOT_REQUIRED)
                .build();
        sagaRepository.save(saga);

        return savedOrder;
    }

    @Transactional
    public void markInventoryReserved(String orderId) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setStatus(SagaStatus.INVENTORY_RESERVED);
        saga.setInventoryReservationStatus(SagaStepStatus.COMPLETED);
        saga.setPaymentStatus(SagaStepStatus.PENDING);
        sagaRepository.save(saga);
    }

    @Transactional
    public void markReservationFailed(String orderId, String failureReason, boolean retryable) {
        Order order = getOrderOrThrow(orderId);
        OrderSaga saga = getSagaOrThrow(orderId);

        saga.setInventoryReservationStatus(SagaStepStatus.FAILED);
        saga.setFailureReason(failureReason);

        if (retryable) {
            saga.setStatus(SagaStatus.FAILED);
        } else {
            order.setOrderStatus(OrderStatus.CANCELLED);
            orderRepository.save(order);
            saga.setStatus(SagaStatus.COMPENSATED);
            saveOrderCancelledOutbox(order, failureReason);
        }

        sagaRepository.save(saga);
    }

    @Transactional
    public void markPaymentPending(String orderId) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setStatus(SagaStatus.PAYMENT_PENDING);
        saga.setPaymentStatus(SagaStepStatus.PENDING);
        sagaRepository.save(saga);
    }

    @Transactional
    public void markPaymentInitiationFailed(String orderId, String failureReason) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setStatus(SagaStatus.FAILED);
        saga.setPaymentStatus(SagaStepStatus.FAILED);
        saga.setFailureReason(failureReason);
        sagaRepository.save(saga);
    }

    @Transactional
    public boolean markPaymentCompletedAndConfirmOrder(PaymentSucceededEvent event) {
        if (event.getEventId() != null && processedSagaEventRepository.existsByEventId(event.getEventId())) {
            log.info("Duplicate PaymentSucceededEvent ignored: eventId={}", event.getEventId());
            return false;
        }

        OrderSaga saga = getSagaOrThrow(event.getOrderId());
        if (saga.getStatus() == SagaStatus.COMPLETED || saga.getStatus() == SagaStatus.PAYMENT_COMPLETED) {
            recordProcessedEventIfPresent(event.getEventId(), "PAYMENT_SUCCEEDED", event.getOrderId());
            log.info("Saga already processed payment success: orderId={}, status={}",
                    event.getOrderId(), saga.getStatus());
            return false;
        }

        if (saga.getStatus() == SagaStatus.COMPENSATING || saga.getStatus() == SagaStatus.COMPENSATED) {
            recordProcessedEventIfPresent(event.getEventId(), "PAYMENT_SUCCEEDED", event.getOrderId());
            log.warn("Ignoring PaymentSucceededEvent for saga in state {}: orderId={}",
                    saga.getStatus(), event.getOrderId());
            return false;
        }

        Order order = getOrderOrThrow(event.getOrderId());
        order.setOrderStatus(OrderStatus.CONFIRMED);
        orderRepository.save(order);

        saga.setStatus(SagaStatus.PAYMENT_COMPLETED);
        saga.setPaymentStatus(SagaStepStatus.COMPLETED);
        sagaRepository.save(saga);

        recordProcessedEventIfPresent(event.getEventId(), "PAYMENT_SUCCEEDED", event.getOrderId());

        outboxService.saveOrderConfirmedEvent(OrderConfirmedEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .orderId(order.getOrderNumber())
                .skuCode(order.getSkuCode())
                .quantity(order.getQuantity())
                .price(order.getPrice())
                .occurredAt(LocalDateTime.now())
                .build());

        return true;
    }

    @Transactional
    public void markSagaCompleted(String orderId) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setStatus(SagaStatus.COMPLETED);
        sagaRepository.save(saga);
    }

    @Transactional
    public void markCommitPendingFailure(String orderId, String failureReason) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setStatus(SagaStatus.FAILED);
        saga.setFailureReason(failureReason);
        sagaRepository.save(saga);
    }

    @Transactional
    public boolean markCompensatingForPaymentFailure(PaymentFailedEvent event) {
        if (event.getEventId() != null && processedSagaEventRepository.existsByEventId(event.getEventId())) {
            log.info("Duplicate PaymentFailedEvent ignored: eventId={}", event.getEventId());
            return false;
        }

        OrderSaga saga = getSagaOrThrow(event.getOrderId());
        if (saga.getStatus() == SagaStatus.COMPENSATED || saga.getStatus() == SagaStatus.COMPLETED) {
            recordProcessedEventIfPresent(event.getEventId(), "PAYMENT_FAILED", event.getOrderId());
            log.info("Saga already finalized as {}: orderId={}", saga.getStatus(), event.getOrderId());
            return false;
        }

        saga.setStatus(SagaStatus.COMPENSATING);
        saga.setPaymentStatus(SagaStepStatus.FAILED);
        saga.setInventoryCompensationStatus(SagaStepStatus.PENDING);
        saga.setFailureReason(event.getFailureReason());
        sagaRepository.save(saga);

        recordProcessedEventIfPresent(event.getEventId(), "PAYMENT_FAILED", event.getOrderId());
        return true;
    }

    @Transactional
    public void markCompensatingForPaymentInitFailure(String orderId, String reason) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setStatus(SagaStatus.COMPENSATING);
        saga.setPaymentStatus(SagaStepStatus.FAILED);
        saga.setInventoryCompensationStatus(SagaStepStatus.PENDING);
        saga.setFailureReason(reason);
        sagaRepository.save(saga);
    }

    @Transactional
    public void markCompensatingForRefund(String orderId, String reason) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setStatus(SagaStatus.COMPENSATING);
        saga.setRefundStatus(SagaStepStatus.PENDING);
        saga.setInventoryCompensationStatus(SagaStepStatus.PENDING);
        saga.setFailureReason(reason);
        sagaRepository.save(saga);
    }

    @Transactional
    public void markRefundCompleted(String orderId) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setRefundStatus(SagaStepStatus.COMPLETED);
        sagaRepository.save(saga);
    }

    @Transactional
    public void markInventoryReleasedAndCompensated(String orderId, String reason) {
        Order order = getOrderOrThrow(orderId);
        OrderSaga saga = getSagaOrThrow(orderId);

        order.setOrderStatus(OrderStatus.CANCELLED);
        orderRepository.save(order);

        saga.setInventoryCompensationStatus(SagaStepStatus.COMPLETED);
        saga.setStatus(SagaStatus.COMPENSATED);
        if (reason != null && !reason.isBlank()) {
            saga.setFailureReason(reason);
        }
        sagaRepository.save(saga);

        saveOrderCancelledOutbox(order, reason);
    }

    @Transactional
    public void markCompensationFailed(String orderId, boolean refundStep, String reason) {
        OrderSaga saga = getSagaOrThrow(orderId);
        saga.setStatus(SagaStatus.FAILED);
        saga.setFailureReason(reason);
        if (refundStep) {
            saga.setRefundStatus(SagaStepStatus.FAILED);
        } else {
            saga.setInventoryCompensationStatus(SagaStepStatus.FAILED);
        }
        sagaRepository.save(saga);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrderWithSagaStatus(String orderId) {
        Order order = getOrderOrThrow(orderId);
        OrderSaga saga = getSagaOrThrow(orderId);
        return new OrderResponse(
                order.getOrderNumber(),
                order.getOrderStatus().name(),
                null,
                saga.getStatus().name()
        );
    }

    private void saveOrderCancelledOutbox(Order order, String reason) {
        outboxService.saveOrderCancelledEvent(OrderCancelledEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .orderId(order.getOrderNumber())
                .skuCode(order.getSkuCode())
                .quantity(order.getQuantity())
                .reason(reason)
                .occurredAt(LocalDateTime.now())
                .build());
    }

    private void recordProcessedEventIfPresent(String eventId, String eventType, String orderId) {
        if (eventId == null || eventId.isBlank()) {
            return;
        }
        processedSagaEventRepository.save(ProcessedSagaEvent.builder()
                .eventId(eventId)
                .eventType(eventType)
                .orderId(orderId)
                .processedAt(LocalDateTime.now())
                .build());
    }

    private Order getOrderOrThrow(String orderId) {
        return orderRepository.findByOrderNumber(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));
    }

    private OrderSaga getSagaOrThrow(String orderId) {
        return sagaRepository.findByOrderId(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Saga not found for order: " + orderId));
    }
}
