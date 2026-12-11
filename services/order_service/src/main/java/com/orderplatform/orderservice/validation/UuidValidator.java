package com.orderplatform.orderservice.validation;

import java.util.UUID;
import java.util.regex.Pattern;

public final class UuidValidator {

    private static final Pattern STRICT_UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private UuidValidator() {
    }

    public static boolean isValidStrictUuid(String value) {
        return value != null && STRICT_UUID_PATTERN.matcher(value).matches();
    }

    public static UUID parseStrictUuid(String value) {
        if (!isValidStrictUuid(value)) {
            throw new IllegalArgumentException("Invalid 36-character UUID");
        }
        return UUID.fromString(value);
    }
}
