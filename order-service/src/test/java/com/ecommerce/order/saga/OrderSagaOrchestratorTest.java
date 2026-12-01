package com.ecommerce.order.saga;

import com.ecommerce.order.client.InventoryRestClient;
import com.ecommerce.order.client.PaymentRestClient;
import com.ecommerce.order.constant.OrderStatus;
import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.dto.OrderResponse;
import com.ecommerce.order.dto.PaymentResponse;
import com.ecommerce.order.entity.Order;
import com.ecommerce.order.event.PaymentFailedEvent;
import com.ecommerce.order.event.PaymentSucceededEvent;
import com.ecommerce.order.exception.InsufficientStockException;
import com.ecommerce.order.exception.InventoryReservationException;
import com.ecommerce.order.exception.InventoryServiceUnavailableException;
import com.ecommerce.order.exception.PaymentProcessingException;
import com.ecommerce.order.exception.PaymentServiceUnavailableException;
import com.ecommerce.order.service.OrderSagaStateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderSagaOrchestratorTest {

    @Mock
    private OrderSagaStateService sagaStateService;

    @Mock
    private InventoryRestClient inventoryRestClient;

    @Mock
    private PaymentRestClient paymentRestClient;

    @Mock
    private SagaCompensationService compensationService;

    private OrderSagaOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        orchestrator = new OrderSagaOrchestrator(
                sagaStateService,
                inventoryRestClient,
                paymentRestClient,
                compensationService
        );
    }

    @Test
    void startSaga_reservesInventoryInitiatesPaymentAndMarksPaymentPending() {
        OrderRequest request = new OrderRequest("IPHONE-15", 2, new BigDecimal("1999.00"), "UPI");
        Order pendingOrder = new Order(1L, "ORD-101", "IPHONE-15", 2, new BigDecimal("1999.00"), OrderStatus.PENDING);
        PaymentResponse paymentResponse = new PaymentResponse(
                10L, "ORD-101", new BigDecimal("1999.00"), "PENDING", "order_rzp_123");

        when(sagaStateService.createPendingOrderAndSaga(request)).thenReturn(pendingOrder);
        when(paymentRestClient.createPayment("ORD-101", new BigDecimal("1999.00"), "UPI"))
                .thenReturn(paymentResponse);

        OrderResponse response = orchestrator.startSaga(request);

        assertThat(response.getOrderNumber()).isEqualTo("ORD-101");
        assertThat(response.getOrderStatus()).isEqualTo("PENDING");
        assertThat(response.getPaymentTransactionId()).isEqualTo("order_rzp_123");
        assertThat(response.getSagaStatus()).isEqualTo("PAYMENT_PENDING");

        InOrder inOrder = inOrder(sagaStateService, inventoryRestClient, paymentRestClient);
        inOrder.verify(sagaStateService).createPendingOrderAndSaga(request);
        inOrder.verify(inventoryRestClient).reserveInventory("ORD-101", "IPHONE-15", 2);
        inOrder.verify(sagaStateService).markInventoryReserved("ORD-101");
        inOrder.verify(paymentRestClient).createPayment("ORD-101", new BigDecimal("1999.00"), "UPI");
        inOrder.verify(sagaStateService).markPaymentPending("ORD-101");
    }

    @Test
    void startSaga_releasesInventoryWhenPaymentCreationFailsPermanently() {
        OrderRequest request = new OrderRequest("IPHONE-15", 2, new BigDecimal("1999.00"));
        Order pendingOrder = new Order(1L, "ORD-101", "IPHONE-15", 2, new BigDecimal("1999.00"), OrderStatus.PENDING);

        when(sagaStateService.createPendingOrderAndSaga(request)).thenReturn(pendingOrder);
        when(paymentRestClient.createPayment("ORD-101", new BigDecimal("1999.00"), "CARD"))
                .thenThrow(new PaymentProcessingException("Bad payment request"));

        assertThatThrownBy(() -> orchestrator.startSaga(request))
                .isInstanceOf(PaymentProcessingException.class);

        verify(sagaStateService).markCompensatingForPaymentInitFailure("ORD-101", "Bad payment request");
        verify(compensationService).releaseInventoryAndCancelOrder("ORD-101", "Bad payment request");
    }

    @Test
    void startSaga_marksPaymentInitiationFailedWithoutReleasingWhenPaymentServiceUnavailable() {
        OrderRequest request = new OrderRequest("IPHONE-15", 2, new BigDecimal("1999.00"));
        Order pendingOrder = new Order(1L, "ORD-101", "IPHONE-15", 2, new BigDecimal("1999.00"), OrderStatus.PENDING);

        when(sagaStateService.createPendingOrderAndSaga(request)).thenReturn(pendingOrder);
        when(paymentRestClient.createPayment("ORD-101", new BigDecimal("1999.00"), "CARD"))
                .thenThrow(new PaymentServiceUnavailableException("Payment service is unavailable",
                        new ResourceAccessException("timeout")));

        assertThatThrownBy(() -> orchestrator.startSaga(request))
                .isInstanceOf(PaymentServiceUnavailableException.class);

        verify(sagaStateService).markPaymentInitiationFailed("ORD-101", "Payment service is unavailable");
        verifyNoInteractions(compensationService);
    }

    @Test
    void startSaga_marksReservationFailedOnInsufficientStock() {
        OrderRequest request = new OrderRequest("IPHONE-15", 50, new BigDecimal("1999.00"));
        Order pendingOrder = new Order(1L, "ORD-102", "IPHONE-15", 50, new BigDecimal("1999.00"), OrderStatus.PENDING);

        when(sagaStateService.createPendingOrderAndSaga(request)).thenReturn(pendingOrder);
        doThrow(new InsufficientStockException("Insufficient stock"))
                .when(inventoryRestClient).reserveInventory("ORD-102", "IPHONE-15", 50);

        assertThatThrownBy(() -> orchestrator.startSaga(request))
                .isInstanceOf(InsufficientStockException.class);

        verify(sagaStateService).markReservationFailed("ORD-102", "Insufficient stock", false);
        verifyNoInteractions(paymentRestClient);
    }

    @Test
    void handlePaymentSuccess_commitsInventoryAndCompletesSaga() {
        PaymentSucceededEvent event = PaymentSucceededEvent.builder()
                .eventId("evt-1")
                .orderId("ORD-101")
                .build();
        when(sagaStateService.markPaymentCompletedAndConfirmOrder(event)).thenReturn(true);

        orchestrator.handlePaymentSuccess(event);

        verify(inventoryRestClient).commitInventory("ORD-101");
        verify(sagaStateService).markSagaCompleted("ORD-101");
        verifyNoInteractions(compensationService);
    }

    @Test
    void handlePaymentSuccess_skipsCommitWhenDuplicateEvent() {
        PaymentSucceededEvent event = PaymentSucceededEvent.builder()
                .eventId("evt-dup")
                .orderId("ORD-101")
                .build();
        when(sagaStateService.markPaymentCompletedAndConfirmOrder(event)).thenReturn(false);

        orchestrator.handlePaymentSuccess(event);

        verifyNoInteractions(inventoryRestClient, compensationService);
    }

    @Test
    void handlePaymentSuccess_triggersRefundCompensationOnPermanentCommitFailure() {
        PaymentSucceededEvent event = PaymentSucceededEvent.builder()
                .eventId("evt-2")
                .orderId("ORD-101")
                .build();
        when(sagaStateService.markPaymentCompletedAndConfirmOrder(event)).thenReturn(true);
        doThrow(new InventoryReservationException("Reservation already released"))
                .when(inventoryRestClient).commitInventory("ORD-101");

        orchestrator.handlePaymentSuccess(event);

        verify(compensationService).compensateAfterPaymentCaptured("ORD-101", "Reservation already released");
        verify(sagaStateService, never()).markSagaCompleted(any());
    }

    @Test
    void handlePaymentSuccess_marksCommitFailureOnTransientInventoryOutage() {
        PaymentSucceededEvent event = PaymentSucceededEvent.builder()
                .eventId("evt-3")
                .orderId("ORD-101")
                .build();
        when(sagaStateService.markPaymentCompletedAndConfirmOrder(event)).thenReturn(true);
        doThrow(new InventoryServiceUnavailableException("Inventory service is unavailable",
                new ResourceAccessException("down")))
                .when(inventoryRestClient).commitInventory("ORD-101");

        orchestrator.handlePaymentSuccess(event);

        verify(sagaStateService).markCommitPendingFailure("ORD-101", "Inventory service is unavailable");
        verifyNoInteractions(compensationService);
    }

    @Test
    void handlePaymentFailure_releasesInventoryAndCancelsOrder() {
        PaymentFailedEvent event = PaymentFailedEvent.builder()
                .eventId("evt-fail")
                .orderId("ORD-102")
                .failureReason("Card declined")
                .build();
        when(sagaStateService.markCompensatingForPaymentFailure(event)).thenReturn(true);

        orchestrator.handlePaymentFailure(event);

        verify(compensationService).releaseInventoryAndCancelOrder("ORD-102", "Card declined");
    }
}
