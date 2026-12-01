package com.ecommerce.order.saga;

import com.ecommerce.order.client.InventoryRestClient;
import com.ecommerce.order.client.PaymentRestClient;
import com.ecommerce.order.constant.OrderStatus;
import com.ecommerce.order.constant.SagaStatus;
import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.dto.OrderResponse;
import com.ecommerce.order.dto.PaymentResponse;
import com.ecommerce.order.entity.Order;
import com.ecommerce.order.event.PaymentFailedEvent;
import com.ecommerce.order.event.PaymentSucceededEvent;
import com.ecommerce.order.exception.InventoryReservationException;
import com.ecommerce.order.exception.InventoryServiceUnavailableException;
import com.ecommerce.order.exception.PaymentProcessingException;
import com.ecommerce.order.exception.PaymentServiceUnavailableException;
import com.ecommerce.order.exception.ResourceNotFoundException;
import com.ecommerce.order.service.OrderSagaStateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderSagaOrchestrator {

    private final OrderSagaStateService sagaStateService;
    private final InventoryRestClient inventoryRestClient;
    private final PaymentRestClient paymentRestClient;
    private final SagaCompensationService compensationService;

    public OrderResponse startSaga(OrderRequest request) {
        Order order = sagaStateService.createPendingOrderAndSaga(request);
        String orderId = order.getOrderNumber();
        log.info("Saga STARTED for orderId={}", orderId);

        // Step 1: Reserve inventory
        try {
            inventoryRestClient.reserveInventory(
                    orderId,
                    request.getSkuCode(),
                    request.getQuantity()
            );
            sagaStateService.markInventoryReserved(orderId);
            log.info("Saga INVENTORY_RESERVED for orderId={}", orderId);
        } catch (InventoryServiceUnavailableException ex) {
            sagaStateService.markReservationFailed(orderId, ex.getMessage(), true);
            throw ex;
        } catch (RuntimeException ex) {
            sagaStateService.markReservationFailed(orderId, ex.getMessage(), false);
            throw ex;
        }

        // Step 2: Initiate payment in Payment Service
        PaymentResponse paymentResponse;
        try {
            paymentResponse = paymentRestClient.createPayment(
                    orderId,
                    order.getPrice(),
                    request.resolvedPaymentMethod()
            );
        } catch (PaymentProcessingException ex) {
            sagaStateService.markCompensatingForPaymentInitFailure(orderId, ex.getMessage());
            compensationService.releaseInventoryAndCancelOrder(orderId, ex.getMessage());
            throw ex;
        } catch (PaymentServiceUnavailableException ex) {
            sagaStateService.markPaymentInitiationFailed(orderId, ex.getMessage());
            throw ex;
        }

        sagaStateService.markPaymentPending(orderId);
        log.info("Saga PAYMENT_PENDING for orderId={}, paymentTxId={}",
                orderId, paymentResponse != null ? paymentResponse.getTransactionId() : null);

        return new OrderResponse(
                orderId,
                OrderStatus.PENDING.name(),
                paymentResponse != null ? paymentResponse.getTransactionId() : null,
                SagaStatus.PAYMENT_PENDING.name()
        );
    }

    public void handlePaymentSuccess(PaymentSucceededEvent event) {
        boolean transitioned = sagaStateService.markPaymentCompletedAndConfirmOrder(event);
        if (!transitioned) {
            return;
        }

        String orderId = event.getOrderId();
        try {
            inventoryRestClient.commitInventory(orderId);
            sagaStateService.markSagaCompleted(orderId);
            log.info("Saga COMPLETED for orderId={}", orderId);
        } catch (ResourceNotFoundException | InventoryReservationException ex) {
            log.error("Permanent inventory commit failure after payment capture for orderId={}", orderId, ex);
            compensationService.compensateAfterPaymentCaptured(orderId, ex.getMessage());
        } catch (Exception ex) {
            log.error("Transient inventory commit failure for orderId={}; leaving recoverable", orderId, ex);
            sagaStateService.markCommitPendingFailure(orderId, ex.getMessage());
        }
    }

    public void handlePaymentFailure(PaymentFailedEvent event) {
        boolean transitioned = sagaStateService.markCompensatingForPaymentFailure(event);
        if (!transitioned) {
            return;
        }

        compensationService.releaseInventoryAndCancelOrder(
                event.getOrderId(),
                event.getFailureReason()
        );
    }
}
