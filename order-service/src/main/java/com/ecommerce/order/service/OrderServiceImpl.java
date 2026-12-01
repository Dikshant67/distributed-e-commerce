package com.ecommerce.order.service;

import com.ecommerce.order.client.InventoryRestClient;
import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.dto.OrderResponse;
import com.ecommerce.order.entity.Order;
import com.ecommerce.order.exception.InventoryServiceUnavailableException;
import com.ecommerce.order.mapper.OrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderServiceImpl implements OrderService {

    private final OrderSagaStateService sagaStateService;
    private final OrderMapper orderMapper;
    private final InventoryRestClient inventoryRestClient;

    @Override
    public OrderResponse PlaceOrder(OrderRequest request) {
        Order order = sagaStateService.createPendingOrderAndSaga(request);
        String orderId = order.getOrderNumber();
        log.info("Created PENDING order and STARTED saga for orderId={}", orderId);

        try {
            inventoryRestClient.reserveInventory(
                    orderId,
                    request.getSkuCode(),
                    request.getQuantity()
            );
            sagaStateService.markInventoryReserved(orderId);
            log.info("Inventory reserved and saga updated to INVENTORY_RESERVED for orderId={}", orderId);
        } catch (InventoryServiceUnavailableException ex) {
            sagaStateService.markReservationFailed(orderId, ex.getMessage(), true);
            throw ex;
        } catch (RuntimeException ex) {
            sagaStateService.markReservationFailed(orderId, ex.getMessage(), false);
            throw ex;
        }

        return orderMapper.toResponse(order);
    }
}
