package com.ecommerce.order.service;

import com.ecommerce.order.client.InventoryRestClient;
import com.ecommerce.order.constant.OrderStatus;
import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.dto.OrderResponse;
import com.ecommerce.order.entity.Order;
import com.ecommerce.order.exception.InsufficientStockException;
import com.ecommerce.order.exception.InventoryServiceUnavailableException;
import com.ecommerce.order.mapper.OrderMapper;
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
class OrderServiceImplTest {

    @Mock
    private OrderSagaStateService sagaStateService;

    @Mock
    private InventoryRestClient inventoryRestClient;

    private OrderServiceImpl orderService;

    @BeforeEach
    void setUp() {
        orderService = new OrderServiceImpl(sagaStateService, new OrderMapper(), inventoryRestClient);
    }

    @Test
    void placeOrder_createsPendingOrderReservesInventoryAndMarksSagaReserved() {
        OrderRequest request = new OrderRequest("IPHONE-15", 2, new BigDecimal("1999.00"));
        Order pendingOrder = new Order(1L, "ORD-101", "IPHONE-15", 2, new BigDecimal("1999.00"), OrderStatus.PENDING);

        when(sagaStateService.createPendingOrderAndSaga(request)).thenReturn(pendingOrder);

        OrderResponse response = orderService.PlaceOrder(request);

        assertThat(response.getOrderNumber()).isEqualTo("ORD-101");
        assertThat(response.getOrderStatus()).isEqualTo("PENDING");

        InOrder inOrder = inOrder(sagaStateService, inventoryRestClient);
        inOrder.verify(sagaStateService).createPendingOrderAndSaga(request);
        inOrder.verify(inventoryRestClient).reserveInventory("ORD-101", "IPHONE-15", 2);
        inOrder.verify(sagaStateService).markInventoryReserved("ORD-101");
    }

    @Test
    void placeOrder_marksNonRetryableFailureWhenInsufficientStock() {
        OrderRequest request = new OrderRequest("IPHONE-15", 20, new BigDecimal("1999.00"));
        Order pendingOrder = new Order(1L, "ORD-102", "IPHONE-15", 20, new BigDecimal("1999.00"), OrderStatus.PENDING);

        when(sagaStateService.createPendingOrderAndSaga(request)).thenReturn(pendingOrder);
        doThrow(new InsufficientStockException("Insufficient stock"))
                .when(inventoryRestClient).reserveInventory("ORD-102", "IPHONE-15", 20);

        assertThatThrownBy(() -> orderService.PlaceOrder(request))
                .isInstanceOf(InsufficientStockException.class);

        verify(sagaStateService).markReservationFailed("ORD-102", "Insufficient stock", false);
        verify(sagaStateService, never()).markInventoryReserved(any());
    }

    @Test
    void placeOrder_marksRetryableFailureWhenInventoryUnavailable() {
        OrderRequest request = new OrderRequest("IPHONE-15", 2, new BigDecimal("1999.00"));
        Order pendingOrder = new Order(1L, "ORD-103", "IPHONE-15", 2, new BigDecimal("1999.00"), OrderStatus.PENDING);

        when(sagaStateService.createPendingOrderAndSaga(request)).thenReturn(pendingOrder);
        doThrow(new InventoryServiceUnavailableException("Inventory service is unavailable", new ResourceAccessException("Connection refused")))
                .when(inventoryRestClient).reserveInventory("ORD-103", "IPHONE-15", 2);

        assertThatThrownBy(() -> orderService.PlaceOrder(request))
                .isInstanceOf(InventoryServiceUnavailableException.class);

        verify(sagaStateService).markReservationFailed("ORD-103", "Inventory service is unavailable", true);
        verify(sagaStateService, never()).markInventoryReserved(any());
    }
}
