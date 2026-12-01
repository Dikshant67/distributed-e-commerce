package com.ecommerce.order.repository;

import com.ecommerce.order.entity.ProcessedSagaEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ProcessedSagaEventRepository extends JpaRepository<ProcessedSagaEvent, Long> {

    boolean existsByEventId(String eventId);
}
