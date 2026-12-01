package com.ecommerce.payment.repository;

import com.ecommerce.payment.entity.PaymentOutboxEvent;
import com.ecommerce.payment.enums.OutboxStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface PaymentOutboxRepository extends JpaRepository<PaymentOutboxEvent, UUID> {

    List<PaymentOutboxEvent> findTop100ByStatusOrderByCreatedAtAsc(OutboxStatus status);
}
