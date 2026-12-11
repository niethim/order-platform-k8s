package com.orderplatform.orderservice.config;

import jakarta.annotation.PostConstruct;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "app.fault")
public class FaultInjectionProperties {

    @DecimalMin("0.0")
    @DecimalMax("1.0")
    private double errorRate = 0.0;

    @Min(0)
    private long consumerDelayMs = 0L;

    @PostConstruct
    public void validate() {
        if (Double.isNaN(errorRate) || Double.isInfinite(errorRate) || errorRate < 0.0 || errorRate > 1.0) {
            throw new IllegalArgumentException("app.fault.error-rate must be between 0.0 and 1.0, got: " + errorRate);
        }
        if (consumerDelayMs < 0L) {
            throw new IllegalArgumentException("app.fault.consumer-delay-ms must be >= 0, got: " + consumerDelayMs);
        }
    }
}
