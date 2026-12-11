package com.orderplatform.orderservice.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.orderplatform.orderservice.exception.NonRetryableEventException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class InventoryEventParserTest {

    private final InventoryEventParser parser = new InventoryEventParser(new ObjectMapper());

    @Test
    void parsesValidReservedEvent() {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "InventoryReserved",
                  "version": 1,
                  "occurredAt": "2026-12-11T05:30:00.250000Z",
                  "orderId": "%s",
                  "sku": "SKU-100",
                  "quantity": 2,
                  "reason": null
                }
                """.formatted(eventId, orderId);

        InventoryEvent event = parser.parse(orderId.toString(), json);
        assertThat(event.eventId()).isEqualTo(eventId);
        assertThat(event.eventType()).isEqualTo("InventoryReserved");
        assertThat(event.version()).isEqualTo(1);
        assertThat(event.orderId()).isEqualTo(orderId);
        assertThat(event.reason()).isNull();
    }

    @Test
    void parsesValidRejectedEventWithReason() {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "InventoryRejected",
                  "version": 1,
                  "orderId": "%s",
                  "reason": "INSUFFICIENT_STOCK"
                }
                """.formatted(eventId, orderId);

        InventoryEvent event = parser.parse(orderId.toString(), json);
        assertThat(event.eventType()).isEqualTo("InventoryRejected");
        assertThat(event.reason()).isEqualTo("INSUFFICIENT_STOCK");
    }

    @Test
    void rejectsMalformedAndInvalidEvents() {
        String validOrderId = UUID.randomUUID().toString();
        String validEventId = UUID.randomUUID().toString();

        assertThatThrownBy(() -> parser.parse(validOrderId, null))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, "   "))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, "{not-json"))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, "[]"))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, """
                {"eventId":"1-2-3-4-5","eventType":"InventoryReserved","version":1,"orderId":"%s"}
                """.formatted(validOrderId)))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, """
                {"eventId":"%s","eventType":"OrderCreated","version":1,"orderId":"%s"}
                """.formatted(validEventId, validOrderId)))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, """
                {"eventId":"%s","eventType":"InventoryReserved","version":2,"orderId":"%s"}
                """.formatted(validEventId, validOrderId)))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, """
                {"eventId":"%s","eventType":"InventoryReserved","version":"1","orderId":"%s"}
                """.formatted(validEventId, validOrderId)))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, """
                {"eventId":"%s","eventType":"InventoryReserved","version":1,"orderId":"1-2-3-4-5"}
                """.formatted(validEventId)))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(UUID.randomUUID().toString(), """
                {"eventId":"%s","eventType":"InventoryReserved","version":1,"orderId":"%s"}
                """.formatted(validEventId, validOrderId)))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(null, """
                {"eventId":"%s","eventType":"InventoryReserved","version":1,"orderId":"%s"}
                """.formatted(validEventId, validOrderId)))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(validOrderId, """
                {"eventId":"%s","eventType":"InventoryRejected","version":1,"orderId":"%s","reason":123}
                """.formatted(validEventId, validOrderId)))
                .isInstanceOf(NonRetryableEventException.class);
    }
}
