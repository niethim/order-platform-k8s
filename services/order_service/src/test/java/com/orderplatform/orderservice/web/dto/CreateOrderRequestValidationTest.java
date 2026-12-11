package com.orderplatform.orderservice.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CreateOrderRequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void acceptsBoundaryValidValues() {
        assertThat(validator.validate(new CreateOrderRequest("SKU", 1))).isEmpty();
        assertThat(validator.validate(new CreateOrderRequest("A".repeat(64), 100))).isEmpty();
        assertThat(validator.validate(new CreateOrderRequest("SKU-100-ABC", 50))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101, Integer.MAX_VALUE})
    void rejectsOutOfRangeQuantity(int quantity) {
        Set<ConstraintViolation<CreateOrderRequest>> violations =
                validator.validate(new CreateOrderRequest("SKU-100", quantity));
        assertThat(violations).isNotEmpty();
    }

    @Test
    void rejectsNullQuantity() {
        Set<ConstraintViolation<CreateOrderRequest>> violations =
                validator.validate(new CreateOrderRequest("SKU-100", null));
        assertThat(violations).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "AB", "sku-100", "SKU_100", "SKU-🚀"})
    void rejectsInvalidSku(String sku) {
        Set<ConstraintViolation<CreateOrderRequest>> violations =
                validator.validate(new CreateOrderRequest(sku, 1));
        assertThat(violations).isNotEmpty();
    }

    @Test
    void rejectsTooLongAndNullSku() {
        assertThat(validator.validate(new CreateOrderRequest("A".repeat(65), 1))).isNotEmpty();
        assertThat(validator.validate(new CreateOrderRequest(null, 1))).isNotEmpty();
    }
}
