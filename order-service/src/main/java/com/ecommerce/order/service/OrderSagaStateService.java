package com.ecommerce.order.service;

import com.ecommerce.order.constant.OrderStatus;
import com.ecommerce.order.constant.SagaStatus;
import com.ecommerce.order.constant.SagaStepStatus;
import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.entity.Order;
import com.ecommerce.order.entity.OrderSaga;
import com.ecommerce.order.exception.ResourceNotFoundException;
import com.ecommerce.order.mapper.OrderMapper;
import com.ecommerce.order.repository.OrderRepository;
import com.ecommerce.order.repository.OrderSagaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Manages short local database transactions for Order and OrderSaga state transitions
 * so remote microservice calls are never executed inside an open DB transaction.
 */
@Service
@RequiredArgsConstructor
public class OrderSagaStateService {

    private final OrderRepository orderRepository;
    private final OrderSagaRepository sagaRepository;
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
        sagaRepository.save(saga);
    }

    @Transactional
    public void markReservationFailed(String orderId, String failureReason, boolean retryable) {
        Order order = orderRepository.findByOrderNumber(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));
        OrderSaga saga = getSagaOrThrow(orderId);

        saga.setInventoryReservationStatus(SagaStepStatus.FAILED);
        saga.setFailureReason(failureReason);

        if (retryable) {
            saga.setStatus(SagaStatus.FAILED);
        } else {
            order.setOrderStatus(OrderStatus.CANCELLED);
            orderRepository.save(order);
            saga.setStatus(SagaStatus.COMPENSATED);
        }

        sagaRepository.save(saga);
    }

    private OrderSaga getSagaOrThrow(String orderId) {
        return sagaRepository.findByOrderId(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Saga not found for order: " + orderId));
    }
}
