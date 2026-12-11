package com.orderplatform.inventory.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * Parsed and validated OrderCreated event from order-events.v1.
 */
public record OrderCreatedEvent(
    UUID eventId,
    UUID orderId,
    UUID customerId,
    String sku,
    int quantity,
    Instant occurredAt
) {
}
