package com.orderplatform.orderservice.messaging;

import java.util.UUID;

public record InventoryEvent(
        UUID eventId,
        String eventType,
        int version,
        UUID orderId,
        String reason
) {
}
