package com.orderplatform.inventory.api;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Strict 36-character canonical UUID parser rejecting shortened forms accepted by UUID.fromString.
 */
public final class UuidFormat {

    private static final Pattern STRICT_UUID = Pattern.compile(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private UuidFormat() {
    }

    public static Optional<UUID> parseStrictUuid(String value) {
        if (value == null || !STRICT_UUID.matcher(value).matches()) {
            return Optional.empty();
        }
        return Optional.of(UUID.fromString(value));
    }
}
