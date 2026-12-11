package com.orderplatform.inventory;

import com.orderplatform.inventory.domain.OutboxEvent;
import com.orderplatform.inventory.repository.OutboxRepository;
import com.orderplatform.inventory.service.OutboxPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest
@AutoConfigureMetrics
@TestPropertySource(properties = {
    "app.env=it4",
    "spring.kafka.consumer.group-id=it4.inventory-service",
    "app.outbox.poll-interval-ms=60000"
})
class InventoryOutboxConcurrencyIntegrationTest extends AbstractIntegrationTest {

    private static final String TOPIC_INVENTORY_EVENTS = "it4.inventory-events.v1";

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ProducerFactory<String, String> producerFactory;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("TRUNCATE TABLE processed_events, outbox_events, stock_items");
    }

    @Test
    void kafkaProducerConfiguresBoundedTimeouts() {
        var props = producerFactory.getConfigurationProperties();
        assertThat(String.valueOf(props.get("max.block.ms"))).isEqualTo("3000");
        assertThat(String.valueOf(props.get("request.timeout.ms"))).isEqualTo("3000");
        assertThat(String.valueOf(props.get("delivery.timeout.ms"))).isEqualTo("5000");
        assertThat(String.valueOf(props.get("enable.idempotence"))).isEqualTo("true");
    }

    @Test
    void concurrentPollersPublishEachPendingRowOnceAndUpdateGauge() throws Exception {
        UUID order1 = UUID.randomUUID();
        UUID order2 = UUID.randomUUID();

        outboxRepository.saveAndFlush(new OutboxEvent(
            UUID.randomUUID(), order1, TOPIC_INVENTORY_EVENTS, "InventoryReserved",
            "{\"orderId\":\"" + order1 + "\"}", "00-11111111111111111111111111111111-1111111111111111-01", Instant.now()
        ));
        outboxRepository.saveAndFlush(new OutboxEvent(
            UUID.randomUUID(), order2, TOPIC_INVENTORY_EVENTS, "InventoryRejected",
            "{\"orderId\":\"" + order2 + "\"}", null, Instant.now().plusMillis(5)
        ));

        Double pendingBefore = meterRegistry.get("outbox_pending_events").gauge().value();
        assertThat(pendingBefore).isEqualTo(2.0);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> worker = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return outboxPublisher.publishPendingBatch();
            };
            Future<Integer> f1 = pool.submit(worker);
            Future<Integer> f2 = pool.submit(worker);
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            int totalPublished = f1.get(15, TimeUnit.SECONDS) + f2.get(15, TimeUnit.SECONDS);
            assertThat(totalPublished).isEqualTo(2);
        }

        assertThat(meterRegistry.get("outbox_pending_events").gauge().value()).isZero();

        try (KafkaConsumer<String, String> consumer = newConsumer(TOPIC_INVENTORY_EVENTS)) {
            List<ConsumerRecord<String, String>> matched = new ArrayList<>();
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                consumer.poll(Duration.ofMillis(150)).forEach(rec -> {
                    if (order1.toString().equals(rec.key()) || order2.toString().equals(rec.key())) {
                        matched.add(rec);
                    }
                });
                return matched.size() >= 2;
            });
            assertThat(matched).hasSize(2);
        }
    }
}
