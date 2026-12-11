package com.orderplatform.inventory.api;

/**
 * Thrown when a requested SKU does not exist in stock_items.
 */
public class StockNotFoundException extends RuntimeException {

    public StockNotFoundException(String sku) {
        super("Stock item not found for sku: " + sku);
    }
}
