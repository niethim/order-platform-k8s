package com.orderplatform.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Inventory stock level entity keyed by SKU with optimistic locking.
 */
@Entity
@Table(name = "stock_items")
@Getter
@NoArgsConstructor
public class StockItem {

    @Id
    @Column(name = "sku", length = 64, nullable = false)
    private String sku;

    @Column(name = "available_qty", nullable = false)
    private int availableQty;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public StockItem(String sku, int availableQty, Instant updatedAt) {
        this.sku = Objects.requireNonNull(sku, "sku must not be null");
        this.availableQty = availableQty;
        this.updatedAt = truncateMicros(updatedAt);
    }

    public void updateAvailableQty(int availableQty, Instant updatedAt) {
        this.availableQty = availableQty;
        this.updatedAt = truncateMicros(updatedAt);
    }

    @PrePersist
    @PreUpdate
    void ensureMicrosPrecision() {
        if (this.updatedAt == null) {
            this.updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        } else {
            this.updatedAt = this.updatedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }

    private static Instant truncateMicros(Instant instant) {
        return Objects.requireNonNull(instant, "updatedAt must not be null").truncatedTo(ChronoUnit.MICROS);
    }
}
