package com.orderplatform.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "orders")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order implements Persistable<UUID> {

    private static final int MAX_FAILURE_REASON_LENGTH = 200;

    @Id
    private UUID id;

    @Transient
    private boolean isNew = false;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "idempotency_key", nullable = false, length = 64)
    private String idempotencyKey;

    @Column(name = "sku", nullable = false, length = 64)
    private String sku;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private OrderStatus status;

    @Column(name = "failure_reason", length = 200)
    private String failureReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static Order createPending(
            UUID id,
            UUID customerId,
            String idempotencyKey,
            String sku,
            int quantity,
            Instant now
    ) {
        Instant truncated = now.truncatedTo(ChronoUnit.MICROS);
        Order order = new Order();
        order.id = id;
        order.isNew = true;
        order.customerId = customerId;
        order.idempotencyKey = idempotencyKey;
        order.sku = sku;
        order.quantity = quantity;
        order.status = OrderStatus.PENDING;
        order.failureReason = null;
        order.version = null;
        order.createdAt = truncated;
        order.updatedAt = truncated;
        return order;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    public boolean confirm(Instant now) {
        if (this.status != OrderStatus.PENDING) {
            return false;
        }
        this.status = OrderStatus.CONFIRMED;
        this.failureReason = null;
        this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
        return true;
    }

    public boolean reject(String reason, Instant now) {
        if (this.status != OrderStatus.PENDING) {
            return false;
        }
        this.status = OrderStatus.REJECTED;
        this.failureReason = truncateReason(reason);
        this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
        return true;
    }

    private static String truncateReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "REJECTED";
        }
        String trimmed = reason.trim();
        return trimmed.length() <= MAX_FAILURE_REASON_LENGTH
                ? trimmed
                : trimmed.substring(0, MAX_FAILURE_REASON_LENGTH);
    }
}
