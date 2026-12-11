package com.orderplatform.inventory.api;

import java.time.Instant;

/**
 * Response payload for GET and PUT /api/inventory/{sku}.
 */
public record StockResponse(
    String sku,
    int availableQty,
    Instant updatedAt
) {
}
