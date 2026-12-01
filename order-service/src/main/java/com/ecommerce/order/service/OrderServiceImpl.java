package com.ecommerce.order.service;

import com.ecommerce.order.dto.OrderRequest;
import com.ecommerce.order.dto.OrderResponse;
import com.ecommerce.order.saga.OrderSagaOrchestrator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private final OrderSagaOrchestrator orderSagaOrchestrator;
    private final OrderSagaStateService sagaStateService;

    @Override
    public OrderResponse PlaceOrder(OrderRequest request) {
        return orderSagaOrchestrator.startSaga(request);
    }

    @Override
    public OrderResponse getOrder(String orderId) {
        return sagaStateService.getOrderWithSagaStatus(orderId);
    }
}
