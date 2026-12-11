package com.orderplatform.gateway.config;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Validated gateway configuration bound from application properties and environment variables.
 */
@ConfigurationProperties(prefix = "gateway")
public record GatewayProperties(
        URI orderServiceUrl,
        URI inventoryServiceUrl,
        Jwt jwt,
        Fault fault) {

    public GatewayProperties {
        if (orderServiceUrl == null) {
            throw new IllegalArgumentException("ORDER_SERVICE_URL must be configured");
        }
        if (inventoryServiceUrl == null) {
            throw new IllegalArgumentException("INVENTORY_SERVICE_URL must be configured");
        }
        if (jwt == null) {
            throw new IllegalArgumentException("JWT_SECRET must be at least 32 UTF-8 bytes");
        }
        if (fault == null) {
            fault = new Fault("0");
        }
    }

    public record Jwt(String secret) {
        public Jwt {
            if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
                throw new IllegalArgumentException("JWT_SECRET must be at least 32 UTF-8 bytes");
            }
        }
    }

    public record Fault(String errorRate) {
        public Fault {
            parseAndValidate(errorRate);
        }

        public double parsedErrorRate() {
            return parseAndValidate(errorRate);
        }

        public static double parseAndValidate(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("FAULT_ERROR_RATE must be a number in [0, 1]");
            }
            final double value;
            try {
                value = Double.parseDouble(raw.trim());
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("FAULT_ERROR_RATE must be a valid number in [0, 1]", ex);
            }
            if (!Double.isFinite(value) || value < 0.0 || value > 1.0) {
                throw new IllegalArgumentException("FAULT_ERROR_RATE must be between 0 and 1 inclusive");
            }
            return value;
        }
    }
}
