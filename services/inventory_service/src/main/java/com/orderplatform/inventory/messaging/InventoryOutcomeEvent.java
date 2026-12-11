package com.orderplatform.inventory.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * Outgoing InventoryReserved / InventoryRejected event contract for inventory-events.v1.
 */
public record InventoryOutcomeEvent(
    UUID eventId,
    String eventType,
    int version,
    Instant occurredAt,
    UUID orderId,
    String sku,
    int quantity,
    String reason
) {
}
