package com.ecommerce.order.service;

import com.ecommerce.order.constant.OrderStatus;
import com.ecommerce.order.constant.SagaStatus;
import com.ecommerce.order.constant.SagaStepStatus;
import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.entity.Order;
import com.ecommerce.order.entity.OrderSaga;
import com.ecommerce.order.mapper.OrderMapper;
import com.ecommerce.order.repository.OrderRepository;
import com.ecommerce.order.repository.OrderSagaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderSagaStateServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderSagaRepository sagaRepository;

    private OrderSagaStateService sagaStateService;

    @BeforeEach
    void setUp() {
        sagaStateService = new OrderSagaStateService(orderRepository, sagaRepository, new OrderMapper());
    }

    @Test
    void createPendingOrderAndSaga_persistsOrderAsPendingAndSagaAsStarted() {
        OrderRequest request = new OrderRequest("IPHONE-15", 2, new BigDecimal("1999.00"));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        Order savedOrder = sagaStateService.createPendingOrderAndSaga(request);

        assertThat(savedOrder.getOrderNumber()).isNotBlank();
        assertThat(savedOrder.getOrderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(savedOrder.getSkuCode()).isEqualTo("IPHONE-15");
        assertThat(savedOrder.getQuantity()).isEqualTo(2);

        ArgumentCaptor<OrderSaga> sagaCaptor = ArgumentCaptor.forClass(OrderSaga.class);
        verify(sagaRepository).save(sagaCaptor.capture());
        OrderSaga saga = sagaCaptor.getValue();
        assertThat(saga.getOrderId()).isEqualTo(savedOrder.getOrderNumber());
        assertThat(saga.getStatus()).isEqualTo(SagaStatus.STARTED);
        assertThat(saga.getInventoryReservationStatus()).isEqualTo(SagaStepStatus.PENDING);
        assertThat(saga.getPaymentStatus()).isEqualTo(SagaStepStatus.NOT_STARTED);
        assertThat(saga.getInventoryCompensationStatus()).isEqualTo(SagaStepStatus.NOT_REQUIRED);
        assertThat(saga.getRefundStatus()).isEqualTo(SagaStepStatus.NOT_REQUIRED);
    }

    @Test
    void markInventoryReserved_updatesSagaStatusAndStepStatus() {
        OrderSaga saga = OrderSaga.builder()
                .orderId("ORD-101")
                .status(SagaStatus.STARTED)
                .inventoryReservationStatus(SagaStepStatus.PENDING)
                .paymentStatus(SagaStepStatus.NOT_STARTED)
                .inventoryCompensationStatus(SagaStepStatus.NOT_REQUIRED)
                .refundStatus(SagaStepStatus.NOT_REQUIRED)
                .build();
        when(sagaRepository.findByOrderId("ORD-101")).thenReturn(Optional.of(saga));

        sagaStateService.markInventoryReserved("ORD-101");

        assertThat(saga.getStatus()).isEqualTo(SagaStatus.INVENTORY_RESERVED);
        assertThat(saga.getInventoryReservationStatus()).isEqualTo(SagaStepStatus.COMPLETED);
        verify(sagaRepository).save(saga);
    }

    @Test
    void markReservationFailed_nonRetryable_cancelsOrderAndCompensatesSaga() {
        Order order = new Order(1L, "ORD-101", "IPHONE-15", 2, BigDecimal.TEN, OrderStatus.PENDING);
        OrderSaga saga = OrderSaga.builder()
                .orderId("ORD-101")
                .status(SagaStatus.STARTED)
                .inventoryReservationStatus(SagaStepStatus.PENDING)
                .paymentStatus(SagaStepStatus.NOT_STARTED)
                .inventoryCompensationStatus(SagaStepStatus.NOT_REQUIRED)
                .refundStatus(SagaStepStatus.NOT_REQUIRED)
                .build();
        when(orderRepository.findByOrderNumber("ORD-101")).thenReturn(Optional.of(order));
        when(sagaRepository.findByOrderId("ORD-101")).thenReturn(Optional.of(saga));

        sagaStateService.markReservationFailed("ORD-101", "Insufficient stock", false);

        assertThat(order.getOrderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(saga.getStatus()).isEqualTo(SagaStatus.COMPENSATED);
        assertThat(saga.getInventoryReservationStatus()).isEqualTo(SagaStepStatus.FAILED);
        assertThat(saga.getFailureReason()).isEqualTo("Insufficient stock");
        verify(orderRepository).save(order);
        verify(sagaRepository).save(saga);
    }

    @Test
    void markReservationFailed_retryable_keepsOrderPendingAndMarksSagaFailed() {
        Order order = new Order(1L, "ORD-101", "IPHONE-15", 2, BigDecimal.TEN, OrderStatus.PENDING);
        OrderSaga saga = OrderSaga.builder()
                .orderId("ORD-101")
                .status(SagaStatus.STARTED)
                .inventoryReservationStatus(SagaStepStatus.PENDING)
                .paymentStatus(SagaStepStatus.NOT_STARTED)
                .inventoryCompensationStatus(SagaStepStatus.NOT_REQUIRED)
                .refundStatus(SagaStepStatus.NOT_REQUIRED)
                .build();
        when(orderRepository.findByOrderNumber("ORD-101")).thenReturn(Optional.of(order));
        when(sagaRepository.findByOrderId("ORD-101")).thenReturn(Optional.of(saga));

        sagaStateService.markReservationFailed("ORD-101", "Inventory unavailable", true);

        assertThat(order.getOrderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(saga.getStatus()).isEqualTo(SagaStatus.FAILED);
        assertThat(saga.getInventoryReservationStatus()).isEqualTo(SagaStepStatus.FAILED);
        verify(orderRepository, never()).save(any());
        verify(sagaRepository).save(saga);
    }
}
