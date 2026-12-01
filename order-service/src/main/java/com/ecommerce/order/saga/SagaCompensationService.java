package com.ecommerce.order.saga;

import com.ecommerce.order.client.InventoryRestClient;
import com.ecommerce.order.client.PaymentRestClient;
import com.ecommerce.order.exception.InventoryReservationException;
import com.ecommerce.order.exception.ResourceNotFoundException;
import com.ecommerce.order.service.OrderSagaStateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class SagaCompensationService {

    private final InventoryRestClient inventoryRestClient;
    private final PaymentRestClient paymentRestClient;
    private final OrderSagaStateService sagaStateService;

    public void releaseInventoryAndCancelOrder(String orderId, String reason) {
        try {
            inventoryRestClient.releaseInventory(orderId);
            sagaStateService.markInventoryReleasedAndCompensated(orderId, reason);
            log.info("Compensated orderId={}: inventory released and order cancelled", orderId);
        } catch (Exception ex) {
            log.error("Inventory release compensation failed for orderId={}", orderId, ex);
            sagaStateService.markCompensationFailed(orderId, false, ex.getMessage());
        }
    }

    public void compensateAfterPaymentCaptured(String orderId, String reason) {
        sagaStateService.markCompensatingForRefund(orderId, reason);

        try {
            paymentRestClient.refundPayment(orderId);
            sagaStateService.markRefundCompleted(orderId);
            log.info("Payment refunded during compensation for orderId={}", orderId);
        } catch (Exception ex) {
            log.error("Payment refund failed during compensation for orderId={}", orderId, ex);
            sagaStateService.markCompensationFailed(orderId, true, ex.getMessage());
            return;
        }

        try {
            inventoryRestClient.releaseInventory(orderId);
        } catch (ResourceNotFoundException | InventoryReservationException ex) {
            log.warn("Inventory reservation already released or missing during refund compensation: orderId={}, msg={}",
                    orderId, ex.getMessage());
        } catch (Exception ex) {
            log.error("Inventory release failed after refund for orderId={}", orderId, ex);
            sagaStateService.markCompensationFailed(orderId, false, ex.getMessage());
            return;
        }

        sagaStateService.markInventoryReleasedAndCompensated(orderId, reason);
    }
}
