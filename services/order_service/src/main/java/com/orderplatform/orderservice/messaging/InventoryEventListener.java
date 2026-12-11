package com.orderplatform.orderservice.messaging;

import com.orderplatform.orderservice.config.FaultInjectionProperties;
import com.orderplatform.orderservice.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class InventoryEventListener {

    private final InventoryEventParser parser;
    private final OrderService orderService;
    private final FaultInjectionProperties faultProperties;

    @KafkaListener(
            topics = "${app.kafka.inventory-events-topic}",
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onMessage(ConsumerRecord<String, String> record) {
        applyConfiguredDelay();
        InventoryEvent event = parser.parse(record.key(), record.value());
        try {
            orderService.applyInventoryEvent(event);
        } catch (ObjectOptimisticLockingFailureException ex) {
            if (orderService.isOrderTerminal(event.orderId())) {
                log.info("Order {} already in terminal state after concurrent update; ignoring event {}",
                        event.orderId(), event.eventId());
                return;
            }
            throw ex;
        }
    }

    private void applyConfiguredDelay() {
        long delayMs = faultProperties.getConsumerDelayMs();
        if (delayMs <= 0L) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during configured consumer delay", ex);
        }
    }
}
