package com.orderplatform.orderservice.web.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateOrderRequest(
        @NotBlank(message = "sku must not be blank")
        @Pattern(regexp = "^[A-Z0-9-]{3,64}$", message = "sku must match ^[A-Z0-9-]{3,64}$")
        String sku,

        @NotNull(message = "quantity must not be null")
        @Min(value = 1, message = "quantity must be between 1 and 100")
        @Max(value = 100, message = "quantity must be between 1 and 100")
        Integer quantity
) {
}
