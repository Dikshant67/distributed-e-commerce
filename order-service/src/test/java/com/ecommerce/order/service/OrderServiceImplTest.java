package com.ecommerce.order.service;

import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.dto.OrderResponse;
import com.ecommerce.order.saga.OrderSagaOrchestrator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceImplTest {

    @Mock
    private OrderSagaOrchestrator orderSagaOrchestrator;

    @Mock
    private OrderSagaStateService sagaStateService;

    private OrderServiceImpl orderService;

    @BeforeEach
    void setUp() {
        orderService = new OrderServiceImpl(orderSagaOrchestrator, sagaStateService);
    }

    @Test
    void placeOrder_delegatesToSagaOrchestrator() {
        OrderRequest request = new OrderRequest("IPHONE-15", 2, new BigDecimal("1999.00"));
        OrderResponse expected = new OrderResponse("ORD-101", "PENDING", "order_rzp_1", "PAYMENT_PENDING");
        when(orderSagaOrchestrator.startSaga(request)).thenReturn(expected);

        OrderResponse actual = orderService.PlaceOrder(request);

        assertThat(actual).isEqualTo(expected);
        verify(orderSagaOrchestrator).startSaga(request);
    }

    @Test
    void getOrder_delegatesToSagaStateService() {
        OrderResponse expected = new OrderResponse("ORD-101", "CONFIRMED", null, "COMPLETED");
        when(sagaStateService.getOrderWithSagaStatus("ORD-101")).thenReturn(expected);

        OrderResponse actual = orderService.getOrder("ORD-101");

        assertThat(actual).isEqualTo(expected);
        verify(sagaStateService).getOrderWithSagaStatus("ORD-101");
    }
}
