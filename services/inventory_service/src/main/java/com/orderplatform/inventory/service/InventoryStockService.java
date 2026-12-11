package com.orderplatform.inventory.service;

import com.orderplatform.inventory.api.StockNotFoundException;
import com.orderplatform.inventory.api.StockResponse;
import com.orderplatform.inventory.domain.StockItem;
import com.orderplatform.inventory.repository.StockItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Service handling REST stock queries and atomic upserts.
 */
@Service
public class InventoryStockService {

    private final StockItemRepository stockItemRepository;

    public InventoryStockService(StockItemRepository stockItemRepository) {
        this.stockItemRepository = stockItemRepository;
    }

    @Transactional
    public StockResponse upsertStock(String sku, int availableQty) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        stockItemRepository.upsertStock(sku, availableQty, now);
        StockItem saved = stockItemRepository.findById(sku)
            .orElseThrow(() -> new StockNotFoundException(sku));
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public StockResponse getStock(String sku) {
        StockItem item = stockItemRepository.findById(sku)
            .orElseThrow(() -> new StockNotFoundException(sku));
        return toResponse(item);
    }

    private static StockResponse toResponse(StockItem item) {
        return new StockResponse(
            item.getSku(),
            item.getAvailableQty(),
            item.getUpdatedAt().truncatedTo(ChronoUnit.MICROS)
        );
    }
}
