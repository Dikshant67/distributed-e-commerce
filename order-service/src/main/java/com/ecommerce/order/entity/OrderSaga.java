package com.ecommerce.order.entity;

import com.ecommerce.order.constant.SagaStatus;
import com.ecommerce.order.constant.SagaStepStatus;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "order_saga",
        indexes = {
                @Index(name = "idx_saga_status", columnList = "status")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OrderSaga {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, unique = true)
    private String orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SagaStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SagaStepStatus inventoryReservationStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SagaStepStatus paymentStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SagaStepStatus inventoryCompensationStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SagaStepStatus refundStatus;

    @Column(length = 1000)
    private String failureReason;

    @Version
    private Long version;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
