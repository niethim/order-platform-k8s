package com.orderplatform.inventory.api;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class UpsertStockRequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 50, 1_000_000})
    void acceptsValidBoundaries(int qty) {
        Set<ConstraintViolation<UpsertStockRequest>> violations = validator.validate(new UpsertStockRequest(qty));
        assertThat(violations).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 1_000_001})
    void rejectsOutOfRangeQuantities(int qty) {
        Set<ConstraintViolation<UpsertStockRequest>> violations = validator.validate(new UpsertStockRequest(qty));
        assertThat(violations).isNotEmpty();
    }

    @Test
    void rejectsNullQuantity() {
        Set<ConstraintViolation<UpsertStockRequest>> violations = validator.validate(new UpsertStockRequest(null));
        assertThat(violations).isNotEmpty();
    }
}
