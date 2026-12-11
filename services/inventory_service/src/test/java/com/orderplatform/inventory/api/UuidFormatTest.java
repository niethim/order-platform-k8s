package com.orderplatform.inventory.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class UuidFormatTest {

    @Test
    void acceptsValidCanonical36CharUuid() {
        String id = "550e8400-e29b-41d4-a716-446655440000";
        assertThat(UuidFormat.parseStrictUuid(id)).contains(UUID.fromString(id));
    }

    @Test
    void acceptsUppercaseHex36CharUuid() {
        String id = "550E8400-E29B-41D4-A716-446655440000";
        assertThat(UuidFormat.parseStrictUuid(id)).contains(UUID.fromString(id));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "   ",
        "1-2-3-4-5",
        "550e8400e29b41d4a716446655440000",
        "550e8400-e29b-41d4-a716-446655440000-extra",
        "550e8400-e29b-41d4-a716-44665544000z",
        "not-a-uuid"
    })
    void rejectsNonCanonicalOrMalformedUuids(String input) {
        assertThat(UuidFormat.parseStrictUuid(input)).isEmpty();
    }
}
