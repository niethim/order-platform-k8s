package com.orderplatform.inventory.repository;

import com.orderplatform.inventory.domain.StockItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

/**
 * Repository for stock_items with atomic conditional reservation and upsert queries.
 */
public interface StockItemRepository extends JpaRepository<StockItem, String> {

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE StockItem s
           SET s.availableQty = s.availableQty - :qty,
               s.version = s.version + 1,
               s.updatedAt = :now
         WHERE s.sku = :sku
           AND s.availableQty >= :qty
        """)
    int reserveStock(@Param("sku") String sku, @Param("qty") int qty, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        INSERT INTO stock_items (sku, available_qty, version, updated_at)
        VALUES (:sku, :availableQty, 0, :now)
        ON CONFLICT (sku) DO UPDATE
            SET available_qty = EXCLUDED.available_qty,
                version = stock_items.version + 1,
                updated_at = EXCLUDED.updated_at
        """, nativeQuery = true)
    void upsertStock(@Param("sku") String sku, @Param("availableQty") int availableQty, @Param("now") Instant now);
}
