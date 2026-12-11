package com.orderplatform.inventory.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Chaos / game-day fault injection properties validated at startup.
 */
@Getter
@Setter
@NoArgsConstructor
@ConfigurationProperties(prefix = "app.fault")
public class FaultProperties {

    private double errorRate = 0.0;
    private long consumerDelayMs = 0L;

    public FaultProperties(double errorRate, long consumerDelayMs) {
        this.errorRate = errorRate;
        this.consumerDelayMs = consumerDelayMs;
    }

    @PostConstruct
    public void validate() {
        if (!Double.isFinite(errorRate) || errorRate < 0.0 || errorRate > 1.0) {
            throw new IllegalArgumentException(
                "FAULT_ERROR_RATE (app.fault.error-rate) must be between 0.0 and 1.0, got: " + errorRate);
        }
        if (consumerDelayMs < 0L) {
            throw new IllegalArgumentException(
                "FAULT_CONSUMER_DELAY_MS (app.fault.consumer-delay-ms) must be >= 0, got: " + consumerDelayMs);
        }
    }
}
