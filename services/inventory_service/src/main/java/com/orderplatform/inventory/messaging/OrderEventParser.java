package com.orderplatform.inventory.messaging;

import com.orderplatform.inventory.api.InventoryController;
import com.orderplatform.inventory.api.UuidFormat;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Strictly parses and validates incoming OrderCreated JSON payloads and Kafka record keys.
 */
@Component
public class OrderEventParser {

    private static final Pattern SKU_PATTERN = Pattern.compile(InventoryController.SKU_REGEX);
    private static final String EXPECTED_EVENT_TYPE = "OrderCreated";
    private static final int EXPECTED_VERSION = 1;

    private final ObjectMapper objectMapper;

    public OrderEventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public OrderCreatedEvent parse(String recordKey, String payload) {
        if (payload == null || payload.isBlank()) {
            throw new NonRetryableEventException("Event payload must not be null or blank");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(payload);
        } catch (RuntimeException ex) {
            throw new NonRetryableEventException("Malformed JSON in OrderCreated event", ex);
        }
        if (root == null || !root.isObject()) {
            throw new NonRetryableEventException("OrderCreated payload must be a JSON object");
        }

        UUID eventId = requireStrictUuid(root, "eventId");
        String eventType = requireText(root, "eventType");
        if (!EXPECTED_EVENT_TYPE.equals(eventType)) {
            throw new NonRetryableEventException("Unsupported eventType: " + eventType);
        }

        JsonNode versionNode = root.get("version");
        if (versionNode == null || !versionNode.isIntegralNumber() || versionNode.asInt() != EXPECTED_VERSION) {
            throw new NonRetryableEventException("Unsupported event version: " + versionNode);
        }

        UUID orderId = requireStrictUuid(root, "orderId");
        if (recordKey == null || !recordKey.equals(orderId.toString())) {
            throw new NonRetryableEventException(
                "Kafka record key must match orderId; key=" + recordKey + ", orderId=" + orderId);
        }

        String sku = requireText(root, "sku");
        if (!SKU_PATTERN.matcher(sku).matches()) {
            throw new NonRetryableEventException("Invalid sku format: " + sku);
        }

        JsonNode qtyNode = root.get("quantity");
        if (qtyNode == null || !qtyNode.isIntegralNumber() || qtyNode.asInt() <= 0) {
            throw new NonRetryableEventException("quantity must be an integer > 0");
        }
        int quantity = qtyNode.asInt();

        UUID customerId = parseOptionalUuid(root, "customerId");
        Instant occurredAt = parseOptionalInstant(root, "occurredAt");

        return new OrderCreatedEvent(eventId, orderId, customerId, sku, quantity, occurredAt);
    }

    private static UUID requireStrictUuid(JsonNode root, String field) {
        String raw = requireText(root, field);
        return UuidFormat.parseStrictUuid(raw)
            .orElseThrow(() -> new NonRetryableEventException(field + " must be a canonical 36-char UUID: " + raw));
    }

    private static UUID parseOptionalUuid(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            throw new NonRetryableEventException(field + " must be a string UUID");
        }
        return UuidFormat.parseStrictUuid(node.asString())
            .orElseThrow(() -> new NonRetryableEventException(field + " must be a canonical 36-char UUID"));
    }

    private static Instant parseOptionalInstant(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return Instant.now();
        }
        if (!node.isString()) {
            throw new NonRetryableEventException(field + " must be an ISO-8601 timestamp string");
        }
        try {
            return Instant.parse(node.asString());
        } catch (DateTimeParseException ex) {
            throw new NonRetryableEventException(field + " must be a valid ISO-8601 timestamp", ex);
        }
    }

    private static String requireText(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.isString() || node.asString().isBlank()) {
            throw new NonRetryableEventException("Missing or blank required string field: " + field);
        }
        return node.asString();
    }
}
