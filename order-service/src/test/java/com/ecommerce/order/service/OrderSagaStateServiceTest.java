package com.ecommerce.order.service;

import com.ecommerce.order.constant.OrderStatus;
import com.ecommerce.order.constant.SagaStatus;
import com.ecommerce.order.constant.SagaStepStatus;
import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.entity.Order;
import com.ecommerce.order.entity.OrderSaga;
import com.ecommerce.order.entity.ProcessedSagaEvent;
import com.ecommerce.order.event.PaymentFailedEvent;
import com.ecommerce.order.event.PaymentSucceededEvent;
import com.ecommerce.order.mapper.OrderMapper;
import com.ecommerce.order.repository.OrderRepository;
import com.ecommerce.order.repository.OrderSagaRepository;
import com.ecommerce.order.repository.ProcessedSagaEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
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

    @Mock
    private ProcessedSagaEventRepository processedSagaEventRepository;

    @Mock
    private OutboxService outboxService;

    private OrderSagaStateService sagaStateService;

    @BeforeEach
    void setUp() {
        sagaStateService = new OrderSagaStateService(
                orderRepository,
                sagaRepository,
                processedSagaEventRepository,
                outboxService,
                new OrderMapper()
        );
    }

    @Test
    void createPendingOrderAndSaga_persistsOrderAsPendingAndSagaAsStarted() {
        OrderRequest request = new OrderRequest("IPHONE-15", 2, new BigDecimal("1999.00"));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        Order savedOrder = sagaStateService.createPendingOrderAndSaga(request);

        assertThat(savedOrder.getOrderNumber()).isNotBlank();
        assertThat(savedOrder.getOrderStatus()).isEqualTo(OrderStatus.PENDING);

        ArgumentCaptor<OrderSaga> sagaCaptor = ArgumentCaptor.forClass(OrderSaga.class);
        verify(sagaRepository).save(sagaCaptor.capture());
        OrderSaga saga = sagaCaptor.getValue();
        assertThat(saga.getStatus()).isEqualTo(SagaStatus.STARTED);
        assertThat(saga.getInventoryReservationStatus()).isEqualTo(SagaStepStatus.PENDING);
        assertThat(saga.getPaymentStatus()).isEqualTo(SagaStepStatus.NOT_STARTED);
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
        assertThat(saga.getPaymentStatus()).isEqualTo(SagaStepStatus.PENDING);
        verify(sagaRepository).save(saga);
    }

    @Test
    void markReservationFailed_nonRetryable_cancelsOrderCompensatesAndWritesOutbox() {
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
        verify(outboxService).saveOrderCancelledEvent(any());
    }

    @Test
    void markPaymentCompletedAndConfirmOrder_confirmsOrderDeduplicatesAndWritesOutbox() {
        Order order = new Order(1L, "ORD-101", "IPHONE-15", 2, new BigDecimal("1999.00"), OrderStatus.PENDING);
        OrderSaga saga = OrderSaga.builder()
                .orderId("ORD-101")
                .status(SagaStatus.PAYMENT_PENDING)
                .inventoryReservationStatus(SagaStepStatus.COMPLETED)
                .paymentStatus(SagaStepStatus.PENDING)
                .inventoryCompensationStatus(SagaStepStatus.NOT_REQUIRED)
                .refundStatus(SagaStepStatus.NOT_REQUIRED)
                .build();
        PaymentSucceededEvent event = PaymentSucceededEvent.builder()
                .eventId("evt-1")
                .orderId("ORD-101")
                .paymentId("10")
                .gatewayPaymentId("pay_1")
                .amount(new BigDecimal("1999.00"))
                .occurredAt(LocalDateTime.now())
                .build();

        when(processedSagaEventRepository.existsByEventId("evt-1")).thenReturn(false);
        when(sagaRepository.findByOrderId("ORD-101")).thenReturn(Optional.of(saga));
        when(orderRepository.findByOrderNumber("ORD-101")).thenReturn(Optional.of(order));

        boolean transitioned = sagaStateService.markPaymentCompletedAndConfirmOrder(event);

        assertThat(transitioned).isTrue();
        assertThat(order.getOrderStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(saga.getStatus()).isEqualTo(SagaStatus.PAYMENT_COMPLETED);
        assertThat(saga.getPaymentStatus()).isEqualTo(SagaStepStatus.COMPLETED);
        verify(processedSagaEventRepository).save(any(ProcessedSagaEvent.class));
        verify(outboxService).saveOrderConfirmedEvent(any());
    }

    @Test
    void markPaymentCompletedAndConfirmOrder_ignoresDuplicateEvent() {
        PaymentSucceededEvent event = PaymentSucceededEvent.builder()
                .eventId("evt-dup")
                .orderId("ORD-101")
                .build();
        when(processedSagaEventRepository.existsByEventId("evt-dup")).thenReturn(true);

        boolean transitioned = sagaStateService.markPaymentCompletedAndConfirmOrder(event);

        assertThat(transitioned).isFalse();
        verifyNoInteractions(sagaRepository, orderRepository, outboxService);
    }

    @Test
    void markCompensatingForPaymentFailure_setsCompensatingAndRecordsEvent() {
        OrderSaga saga = OrderSaga.builder()
                .orderId("ORD-102")
                .status(SagaStatus.PAYMENT_PENDING)
                .inventoryReservationStatus(SagaStepStatus.COMPLETED)
                .paymentStatus(SagaStepStatus.PENDING)
                .inventoryCompensationStatus(SagaStepStatus.NOT_REQUIRED)
                .refundStatus(SagaStepStatus.NOT_REQUIRED)
                .build();
        PaymentFailedEvent event = PaymentFailedEvent.builder()
                .eventId("evt-fail-1")
                .orderId("ORD-102")
                .paymentId("11")
                .failureReason("Card declined")
                .occurredAt(LocalDateTime.now())
                .build();

        when(processedSagaEventRepository.existsByEventId("evt-fail-1")).thenReturn(false);
        when(sagaRepository.findByOrderId("ORD-102")).thenReturn(Optional.of(saga));

        boolean transitioned = sagaStateService.markCompensatingForPaymentFailure(event);

        assertThat(transitioned).isTrue();
        assertThat(saga.getStatus()).isEqualTo(SagaStatus.COMPENSATING);
        assertThat(saga.getPaymentStatus()).isEqualTo(SagaStepStatus.FAILED);
        assertThat(saga.getInventoryCompensationStatus()).isEqualTo(SagaStepStatus.PENDING);
        verify(processedSagaEventRepository).save(any(ProcessedSagaEvent.class));
    }

    @Test
    void markInventoryReleasedAndCompensated_cancelsOrderAndWritesOutbox() {
        Order order = new Order(1L, "ORD-102", "IPHONE-15", 2, BigDecimal.TEN, OrderStatus.PENDING);
        OrderSaga saga = OrderSaga.builder()
                .orderId("ORD-102")
                .status(SagaStatus.COMPENSATING)
                .inventoryCompensationStatus(SagaStepStatus.PENDING)
                .build();
        when(orderRepository.findByOrderNumber("ORD-102")).thenReturn(Optional.of(order));
        when(sagaRepository.findByOrderId("ORD-102")).thenReturn(Optional.of(saga));

        sagaStateService.markInventoryReleasedAndCompensated("ORD-102", "Card declined");

        assertThat(order.getOrderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(saga.getStatus()).isEqualTo(SagaStatus.COMPENSATED);
        assertThat(saga.getInventoryCompensationStatus()).isEqualTo(SagaStepStatus.COMPLETED);
        verify(outboxService).saveOrderCancelledEvent(any());
    }
}
