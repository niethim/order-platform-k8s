package com.orderplatform.inventory;

import com.orderplatform.inventory.service.InventoryReservationService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest
@TestPropertySource(properties = {
    "app.env=it3",
    "spring.kafka.consumer.group-id=it3.inventory-service"
})
class InventoryRetryDltIntegrationTest extends AbstractIntegrationTest {

    private static final String TOPIC_ORDER_EVENTS = "it3.order-events.v1";
    private static final String TOPIC_ORDER_DLT = "it3.order-events.v1.dlt";

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @MockitoSpyBean
    private InventoryReservationService reservationService;

    @Test
    void transientFailureRetriesThreeTimesThenRoutesToDltOnSamePartition() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        int targetPartition = 1;

        doThrow(new TransientDataAccessResourceException("simulated transient DB failure"))
            .when(reservationService)
            .reserveForOrder(argThat(evt -> evt != null && orderId.equals(evt.orderId())), any());

        String payload = """
            {
              "eventId": "%s",
              "eventType": "OrderCreated",
              "version": 1,
              "occurredAt": "%s",
              "orderId": "%s",
              "customerId": "%s",
              "sku": "SKU-RETRY",
              "quantity": 1
            }
            """.formatted(eventId, Instant.now().toString(), orderId, UUID.randomUUID());

        kafkaTemplate.send(new ProducerRecord<>(TOPIC_ORDER_EVENTS, targetPartition, orderId.toString(), payload))
            .get(10, TimeUnit.SECONDS);

        try (KafkaConsumer<String, String> dltConsumer = newConsumer(TOPIC_ORDER_DLT)) {
            List<ConsumerRecord<String, String>> dltRecords = new ArrayList<>();
            await().atMost(Duration.ofSeconds(20)).until(() -> {
                dltConsumer.poll(Duration.ofMillis(150)).forEach(rec -> {
                    if (orderId.toString().equals(rec.key())) {
                        dltRecords.add(rec);
                    }
                });
                return !dltRecords.isEmpty();
            });
            assertThat(dltRecords).hasSize(1);
            assertThat(dltRecords.getFirst().partition()).isEqualTo(targetPartition);
        }

        verify(reservationService, times(3))
            .reserveForOrder(argThat(evt -> evt != null && orderId.equals(evt.orderId())), any());
    }
}
