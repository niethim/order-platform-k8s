package com.orderplatform.orderservice.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private String env = "local";
    private Kafka kafka = new Kafka();
    private Outbox outbox = new Outbox();

    @Getter
    @Setter
    public static class Kafka {
        private String orderEventsTopic = "local.order-events.v1";
        private String inventoryEventsTopic = "local.inventory-events.v1";
    }

    @Getter
    @Setter
    public static class Outbox {
        private long pollIntervalMs = 250L;
        private int batchSize = 50;
    }
}
