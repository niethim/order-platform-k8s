package com.orderplatform.orderservice.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class UuidValidatorTest {

    @Test
    void acceptsValid36CharacterUuids() {
        String lower = "550e8400-e29b-41d4-a716-446655440000";
        String upper = "550E8400-E29B-41D4-A716-446655440000";

        assertThat(UuidValidator.isValidStrictUuid(lower)).isTrue();
        assertThat(UuidValidator.isValidStrictUuid(upper)).isTrue();
        assertThat(UuidValidator.parseStrictUuid(lower)).isEqualTo(UUID.fromString(lower));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "1-2-3-4-5",
            "550e8400e29b41d4a716446655440000",
            "550e8400-e29b-41d4-a716-44665544000",
            "550e8400-e29b-41d4-a716-4466554400000",
            "550e8400-e29b-41d4-a716-44665544000g",
            " 550e8400-e29b-41d4-a716-446655440000",
            "not-a-uuid"
    })
    void rejectsInvalidOrShortenedUuids(String candidate) {
        assertThat(UuidValidator.isValidStrictUuid(candidate)).isFalse();
        assertThatThrownBy(() -> UuidValidator.parseStrictUuid(candidate))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
