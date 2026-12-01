package com.ecommerce.order.saga;

import com.ecommerce.order.client.InventoryRestClient;
import com.ecommerce.order.client.PaymentRestClient;
import com.ecommerce.order.exception.InventoryServiceUnavailableException;
import com.ecommerce.order.exception.PaymentProcessingException;
import com.ecommerce.order.exception.ResourceNotFoundException;
import com.ecommerce.order.service.OrderSagaStateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SagaCompensationServiceTest {

    @Mock
    private InventoryRestClient inventoryRestClient;

    @Mock
    private PaymentRestClient paymentRestClient;

    @Mock
    private OrderSagaStateService sagaStateService;

    private SagaCompensationService compensationService;

    @BeforeEach
    void setUp() {
        compensationService = new SagaCompensationService(
                inventoryRestClient,
                paymentRestClient,
                sagaStateService
        );
    }

    @Test
    void releaseInventoryAndCancelOrder_marksCompensatedOnSuccess() {
        compensationService.releaseInventoryAndCancelOrder("ORD-101", "Payment failed");

        verify(inventoryRestClient).releaseInventory("ORD-101");
        verify(sagaStateService).markInventoryReleasedAndCompensated("ORD-101", "Payment failed");
    }

    @Test
    void releaseInventoryAndCancelOrder_marksCompensationFailedWhenInventoryDown() {
        doThrow(new InventoryServiceUnavailableException("Inventory unavailable", new ResourceAccessException("down")))
                .when(inventoryRestClient).releaseInventory("ORD-101");

        compensationService.releaseInventoryAndCancelOrder("ORD-101", "Payment failed");

        verify(sagaStateService).markCompensationFailed("ORD-101", false, "Inventory unavailable");
        verify(sagaStateService, never()).markInventoryReleasedAndCompensated(any(), any());
    }

    @Test
    void compensateAfterPaymentCaptured_refundsReleasesAndMarksCompensated() {
        compensationService.compensateAfterPaymentCaptured("ORD-101", "Commit failed");

        verify(sagaStateService).markCompensatingForRefund("ORD-101", "Commit failed");
        verify(paymentRestClient).refundPayment("ORD-101");
        verify(sagaStateService).markRefundCompleted("ORD-101");
        verify(inventoryRestClient).releaseInventory("ORD-101");
        verify(sagaStateService).markInventoryReleasedAndCompensated("ORD-101", "Commit failed");
    }

    @Test
    void compensateAfterPaymentCaptured_stopsIfRefundFails() {
        when(paymentRestClient.refundPayment("ORD-101"))
                .thenThrow(new PaymentProcessingException("Refund failed"));

        compensationService.compensateAfterPaymentCaptured("ORD-101", "Commit failed");

        verify(sagaStateService).markCompensationFailed("ORD-101", true, "Refund failed");
        verifyNoInteractions(inventoryRestClient);
        verify(sagaStateService, never()).markInventoryReleasedAndCompensated(any(), any());
    }

    @Test
    void compensateAfterPaymentCaptured_continuesIfReservationAlreadyMissing() {
        doThrow(new ResourceNotFoundException("Missing"))
                .when(inventoryRestClient).releaseInventory("ORD-101");

        compensationService.compensateAfterPaymentCaptured("ORD-101", "Commit failed");

        verify(paymentRestClient).refundPayment("ORD-101");
        verify(sagaStateService).markRefundCompleted("ORD-101");
        verify(sagaStateService).markInventoryReleasedAndCompensated("ORD-101", "Commit failed");
    }
}
