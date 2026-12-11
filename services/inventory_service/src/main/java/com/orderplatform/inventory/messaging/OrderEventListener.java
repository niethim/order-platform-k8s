package com.orderplatform.inventory.messaging;

import com.orderplatform.inventory.config.FaultProperties;
import com.orderplatform.inventory.service.InventoryReservationService;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Kafka consumer for order-events.v1 delegating to idempotent stock reservation.
 */
@Slf4j
@Component
public class OrderEventListener {

    private static final String TRACEPARENT_HEADER = "traceparent";
    private static final int MAX_TRACEPARENT_LEN = 128;

    private final OrderEventParser parser;
    private final InventoryReservationService reservationService;
    private final FaultProperties faultProperties;

    public OrderEventListener(
            OrderEventParser parser,
            InventoryReservationService reservationService,
            FaultProperties faultProperties) {
        this.parser = parser;
        this.reservationService = reservationService;
        this.faultProperties = faultProperties;
    }

    @KafkaListener(
        topics = "${app.kafka.order-events-topic}",
        groupId = "${spring.kafka.consumer.group-id}",
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void onOrderEvent(ConsumerRecord<String, String> record) {
        applyConsumerFaultDelay();
        OrderCreatedEvent event = parser.parse(record.key(), record.value());
        String traceparent = extractTraceparent(record);
        reservationService.reserveForOrder(event, traceparent);
    }

    private void applyConsumerFaultDelay() {
        long delayMs = faultProperties.getConsumerDelayMs();
        if (delayMs > 0L) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted during consumer fault delay", ex);
            }
        }
    }

    private static String extractTraceparent(ConsumerRecord<String, String> record) {
        Header header = record.headers().lastHeader(TRACEPARENT_HEADER);
        if (header != null && header.value() != null) {
            String value = new String(header.value(), StandardCharsets.UTF_8).trim();
            if (!value.isEmpty() && value.length() <= MAX_TRACEPARENT_LEN) {
                return value;
            }
        }
        String traceId = MDC.get("trace_id");
        String spanId = MDC.get("span_id");
        if (traceId != null && traceId.length() == 32 && spanId != null && spanId.length() == 16) {
            return "00-" + traceId + "-" + spanId + "-01";
        }
        return null;
    }
}
