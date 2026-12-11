package com.orderplatform.inventory.messaging;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderEventParserTest {

    private final OrderEventParser parser = new OrderEventParser(new ObjectMapper());

    @Test
    void parsesValidOrderCreatedEvent() {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        String payload = """
            {
              "eventId": "%s",
              "eventType": "OrderCreated",
              "version": 1,
              "occurredAt": "2026-12-11T05:30:00.123456Z",
              "orderId": "%s",
              "customerId": "%s",
              "sku": "SKU-100",
              "quantity": 2
            }
            """.formatted(eventId, orderId, customerId);

        OrderCreatedEvent event = parser.parse(orderId.toString(), payload);
        assertThat(event.eventId()).isEqualTo(eventId);
        assertThat(event.orderId()).isEqualTo(orderId);
        assertThat(event.customerId()).isEqualTo(customerId);
        assertThat(event.sku()).isEqualTo("SKU-100");
        assertThat(event.quantity()).isEqualTo(2);
        assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-12-11T05:30:00.123456Z"));
    }

    @Test
    void rejectsMalformedJson() {
        assertThatThrownBy(() -> parser.parse("any", "{not-json"))
            .isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void rejectsKeyMismatch() {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID otherKey = UUID.randomUUID();
        String payload = validPayload(eventId.toString(), "OrderCreated", 1, orderId.toString(), "SKU-100", 2);

        assertThatThrownBy(() -> parser.parse(otherKey.toString(), payload))
            .isInstanceOf(NonRetryableEventException.class)
            .hasMessageContaining("key");
    }

    @Test
    void rejectsNullKey() {
        String orderId = UUID.randomUUID().toString();
        String payload = validPayload(UUID.randomUUID().toString(), "OrderCreated", 1, orderId, "SKU-100", 1);

        assertThatThrownBy(() -> parser.parse(null, payload))
            .isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void rejectsWrongEventTypeAndVersion() {
        String orderId = UUID.randomUUID().toString();
        String wrongType = validPayload(UUID.randomUUID().toString(), "OrderCancelled", 1, orderId, "SKU-100", 1);
        String wrongVersion = validPayload(UUID.randomUUID().toString(), "OrderCreated", 2, orderId, "SKU-100", 1);

        assertThatThrownBy(() -> parser.parse(orderId, wrongType))
            .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse(orderId, wrongVersion))
            .isInstanceOf(NonRetryableEventException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -100})
    void rejectsNonPositiveQuantity(int qty) {
        String orderId = UUID.randomUUID().toString();
        String payload = validPayload(UUID.randomUUID().toString(), "OrderCreated", 1, orderId, "SKU-100", qty);

        assertThatThrownBy(() -> parser.parse(orderId, payload))
            .isInstanceOf(NonRetryableEventException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"AB", "sku-100", "SKU_100", ""})
    void rejectsInvalidSku(String sku) {
        String orderId = UUID.randomUUID().toString();
        String payload = validPayload(UUID.randomUUID().toString(), "OrderCreated", 1, orderId, sku, 1);

        assertThatThrownBy(() -> parser.parse(orderId, payload))
            .isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void rejectsShortenedUuidInEventIdOrOrderId() {
        String orderId = UUID.randomUUID().toString();
        String badEventId = validPayload("1-2-3-4-5", "OrderCreated", 1, orderId, "SKU-100", 1);
        String badOrderId = validPayload(UUID.randomUUID().toString(), "OrderCreated", 1, "1-2-3-4-5", "SKU-100", 1);

        assertThatThrownBy(() -> parser.parse(orderId, badEventId))
            .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.parse("1-2-3-4-5", badOrderId))
            .isInstanceOf(NonRetryableEventException.class);
    }

    private static String validPayload(String eventId, String eventType, int version, String orderId, String sku, int qty) {
        return """
            {
              "eventId": "%s",
              "eventType": "%s",
              "version": %d,
              "occurredAt": "2026-12-11T05:30:00Z",
              "orderId": "%s",
              "customerId": "%s",
              "sku": "%s",
              "quantity": %d
            }
            """.formatted(eventId, eventType, version, orderId, UUID.randomUUID(), sku, qty);
    }
}
