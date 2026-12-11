package com.orderplatform.inventory.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Request body for PUT /api/inventory/{sku}.
 */
public record UpsertStockRequest(
    @NotNull(message = "availableQty is required")
    @Min(value = 0, message = "availableQty must be between 0 and 1000000")
    @Max(value = 1_000_000, message = "availableQty must be between 0 and 1000000")
    Integer availableQty
) {
}
