package com.orderplatform.inventory.api;

import com.orderplatform.inventory.service.InventoryStockService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for managing and querying SKU stock levels.
 */
@RestController
@RequestMapping("/api/inventory")
@Validated
public class InventoryController {

    public static final String SKU_REGEX = "^[A-Z0-9-]{3,64}$";

    private final InventoryStockService stockService;

    public InventoryController(InventoryStockService stockService) {
        this.stockService = stockService;
    }

    @PutMapping("/{sku}")
    public ResponseEntity<StockResponse> upsertStock(
            @PathVariable @Pattern(regexp = SKU_REGEX, message = "sku must match ^[A-Z0-9-]{3,64}$") String sku,
            @Valid @RequestBody UpsertStockRequest request) {
        return ResponseEntity.ok(stockService.upsertStock(sku, request.availableQty()));
    }

    @GetMapping("/{sku}")
    public ResponseEntity<StockResponse> getStock(
            @PathVariable @Pattern(regexp = SKU_REGEX, message = "sku must match ^[A-Z0-9-]{3,64}$") String sku) {
        return ResponseEntity.ok(stockService.getStock(sku));
    }
}
