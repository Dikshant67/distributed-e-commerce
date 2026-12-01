package com.ecommerce.order.repository;

import com.ecommerce.order.constant.SagaStatus;
import com.ecommerce.order.entity.OrderSaga;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderSagaRepository extends JpaRepository<OrderSaga, Long> {

    Optional<OrderSaga> findByOrderId(String orderId);

    List<OrderSaga> findByStatusIn(Collection<SagaStatus> statuses);
}
