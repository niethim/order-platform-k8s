package com.orderplatform.orderservice.messaging;

import com.orderplatform.orderservice.exception.NonRetryableEventException;
import com.orderplatform.orderservice.validation.UuidValidator;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class InventoryEventParser {

    public static final String EVENT_RESERVED = "InventoryReserved";
    public static final String EVENT_REJECTED = "InventoryRejected";
    private static final Set<String> SUPPORTED_TYPES = Set.of(EVENT_RESERVED, EVENT_REJECTED);

    private final ObjectMapper objectMapper;

    public InventoryEvent parse(String recordKey, String payload) {
        if (payload == null || payload.isBlank()) {
            throw new NonRetryableEventException("Event payload must not be blank");
        }

        final JsonNode root;
        try {
            root = objectMapper.readTree(payload);
        } catch (JacksonException ex) {
            throw new NonRetryableEventException("Malformed JSON inventory event", ex);
        }

        if (root == null || !root.isObject()) {
            throw new NonRetryableEventException("Inventory event JSON must be an object");
        }

        String eventIdRaw = requireNonBlankText(root, "eventId");
        if (!UuidValidator.isValidStrictUuid(eventIdRaw)) {
            throw new NonRetryableEventException("eventId must be a valid 36-character UUID");
        }

        String eventType = requireNonBlankText(root, "eventType");
        if (!SUPPORTED_TYPES.contains(eventType)) {
            throw new NonRetryableEventException("Unsupported eventType: " + eventType);
        }

        JsonNode versionNode = root.get("version");
        if (versionNode == null || !versionNode.isIntegralNumber() || versionNode.intValue() != 1) {
            throw new NonRetryableEventException("version must equal 1");
        }

        String orderIdRaw = requireNonBlankText(root, "orderId");
        if (!UuidValidator.isValidStrictUuid(orderIdRaw)) {
            throw new NonRetryableEventException("orderId must be a valid 36-character UUID");
        }

        if (recordKey == null || !recordKey.equals(orderIdRaw)) {
            throw new NonRetryableEventException("Kafka record key does not match event orderId");
        }

        JsonNode reasonNode = root.get("reason");
        String reason = null;
        if (reasonNode != null && !reasonNode.isNull()) {
            if (!reasonNode.isString()) {
                throw new NonRetryableEventException("reason must be a string or null");
            }
            reason = reasonNode.stringValue();
        }

        return new InventoryEvent(
                UUID.fromString(eventIdRaw),
                eventType,
                1,
                UUID.fromString(orderIdRaw),
                reason
        );
    }

    private static String requireNonBlankText(JsonNode root, String fieldName) {
        JsonNode node = root.get(fieldName);
        if (node == null || !node.isString()) {
            throw new NonRetryableEventException("Missing or non-string field: " + fieldName);
        }
        String value = node.stringValue();
        if (value == null || value.isBlank()) {
            throw new NonRetryableEventException("Blank field: " + fieldName);
        }
        return value;
    }
}
