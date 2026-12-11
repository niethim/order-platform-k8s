package com.orderplatform.inventory;

import com.orderplatform.inventory.api.CustomerIdentityFilter;
import com.orderplatform.inventory.messaging.OrderCreatedEvent;
import com.orderplatform.inventory.repository.OutboxRepository;
import com.orderplatform.inventory.repository.ProcessedEventRepository;
import com.orderplatform.inventory.repository.StockItemRepository;
import com.orderplatform.inventory.service.InventoryReservationService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@AutoConfigureMetrics
@TestPropertySource(properties = {
    "app.env=it1",
    "spring.kafka.consumer.group-id=it1.inventory-service",
    "app.outbox.poll-interval-ms=100"
})
class InventoryServiceIntegrationTest extends AbstractIntegrationTest {

    private static final String TOPIC_ORDER_EVENTS = "it1.order-events.v1";
    private static final String TOPIC_ORDER_DLT = "it1.order-events.v1.dlt";
    private static final String TOPIC_INVENTORY_EVENTS = "it1.inventory-events.v1";
    private static final String CUSTOMER_ID = UUID.randomUUID().toString();

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StockItemRepository stockItemRepository;

    @Autowired
    private ProcessedEventRepository processedEventRepository;

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private InventoryReservationService reservationService;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("TRUNCATE TABLE processed_events, outbox_events, stock_items");
    }

    @Test
    void restApiUpsertsAndQueriesStockWithMicrosPrecision() throws Exception {
        mockMvc.perform(put("/api/inventory/SKU-API-1")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"availableQty\": 42}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sku").value("SKU-API-1"))
            .andExpect(jsonPath("$.availableQty").value(42));

        mockMvc.perform(put("/api/inventory/SKU-API-1")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"availableQty\": 15}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.availableQty").value(15));

        mockMvc.perform(get("/api/inventory/SKU-API-1")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.availableQty").value(15));

        var saved = stockItemRepository.findById("SKU-API-1").orElseThrow();
        assertThat(saved.getVersion()).isEqualTo(1L);
        assertThat(saved.getUpdatedAt().getNano() % 1000).isZero();
    }

    @Test
    void reservesBoundaryQuantityAndPropagatesTraceparentViaOutbox() throws Exception {
        upsertStock("SKU-BOUNDARY", 5);

        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        sendOrderCreated(eventId, orderId, "SKU-BOUNDARY", 5, traceparent);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            var stock = stockItemRepository.findById("SKU-BOUNDARY").orElseThrow();
            assertThat(stock.getAvailableQty()).isZero();
            assertThat(processedEventRepository.existsById(eventId)).isTrue();
            var outboxRows = outboxRepository.findAll();
            assertThat(outboxRows).hasSize(1);
            assertThat(outboxRows.getFirst().getPublishedAt()).isNotNull();
        });

        try (KafkaConsumer<String, String> consumer = newConsumer(TOPIC_INVENTORY_EVENTS)) {
            List<ConsumerRecord<String, String>> matching = pollForOrderIds(consumer, List.of(orderId), Duration.ofSeconds(15));
            assertThat(matching).hasSize(1);
            ConsumerRecord<String, String> outRecord = matching.getFirst();
            assertThat(outRecord.key()).isEqualTo(orderId.toString());
            assertThat(new String(outRecord.headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8))
                .isEqualTo(traceparent);
            JsonNode json = objectMapper.readTree(outRecord.value());
            assertThat(json.get("eventType").asString()).isEqualTo("InventoryReserved");
            assertThat(json.get("version").asInt()).isEqualTo(1);
            assertThat(json.get("sku").asString()).isEqualTo("SKU-BOUNDARY");
            assertThat(json.get("quantity").asInt()).isEqualTo(5);
            assertThat(json.get("reason").isNull()).isTrue();
        }
    }

    @Test
    void rejectsInsufficientStockAndMissingSku() throws Exception {
        upsertStock("SKU-LOW", 2);

        UUID orderInsufficient = UUID.randomUUID();
        UUID orderMissing = UUID.randomUUID();
        sendOrderCreated(UUID.randomUUID(), orderInsufficient, "SKU-LOW", 3, null);
        sendOrderCreated(UUID.randomUUID(), orderMissing, "SKU-MISSING", 1, null);

        try (KafkaConsumer<String, String> consumer = newConsumer(TOPIC_INVENTORY_EVENTS)) {
            List<ConsumerRecord<String, String>> records = pollForOrderIds(
                consumer, List.of(orderInsufficient, orderMissing), Duration.ofSeconds(15));
            assertThat(records).hasSize(2);

            JsonNode lowNode = findByOrderId(records, orderInsufficient);
            assertThat(lowNode.get("eventType").asString()).isEqualTo("InventoryRejected");
            assertThat(lowNode.get("reason").asString()).isEqualTo("INSUFFICIENT_STOCK");

            JsonNode missingNode = findByOrderId(records, orderMissing);
            assertThat(missingNode.get("eventType").asString()).isEqualTo("InventoryRejected");
            assertThat(missingNode.get("reason").asString()).isEqualTo("SKU_NOT_FOUND");
        }

        assertThat(stockItemRepository.findById("SKU-LOW").orElseThrow().getAvailableQty()).isEqualTo(2);
    }

    @Test
    void deduplicatesDuplicateEventIdBothViaKafkaAndConcurrentRebalance() throws Exception {
        upsertStock("SKU-DEDUP", 10);

        UUID duplicateEventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        sendOrderCreated(duplicateEventId, orderId, "SKU-DEDUP", 4, null);
        sendOrderCreated(duplicateEventId, orderId, "SKU-DEDUP", 4, null);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(processedEventRepository.existsById(duplicateEventId)).isTrue();
            assertThat(stockItemRepository.findById("SKU-DEDUP").orElseThrow().getAvailableQty()).isEqualTo(6);
            assertThat(outboxRepository.findAll()).hasSize(1);
        });

        // Concurrent rebalance simulation on a second eventId directly at service boundary
        UUID concurrentEventId = UUID.randomUUID();
        UUID concurrentOrderId = UUID.randomUUID();
        OrderCreatedEvent event = new OrderCreatedEvent(
            concurrentEventId, concurrentOrderId, UUID.randomUUID(), "SKU-DEDUP", 2, Instant.now());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<InventoryReservationService.ReservationOutcome> task = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return reservationService.reserveForOrder(event, null);
            };
            Future<InventoryReservationService.ReservationOutcome> f1 = pool.submit(task);
            Future<InventoryReservationService.ReservationOutcome> f2 = pool.submit(task);
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            List<InventoryReservationService.ReservationOutcome> outcomes = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder(
                InventoryReservationService.ReservationOutcome.RESERVED,
                InventoryReservationService.ReservationOutcome.DUPLICATE
            );
        }

        assertThat(stockItemRepository.findById("SKU-DEDUP").orElseThrow().getAvailableQty()).isEqualTo(4);
        assertThat(outboxRepository.findAll()).hasSize(2);
    }

    @Test
    void concurrentOrdersNeverDriveStockNegative() throws Exception {
        upsertStock("SKU-RACE", 5);

        int totalOrders = 10;
        List<UUID> orderIds = new ArrayList<>();
        for (int i = 0; i < totalOrders; i++) {
            UUID orderId = UUID.randomUUID();
            orderIds.add(orderId);
            sendOrderCreated(UUID.randomUUID(), orderId, "SKU-RACE", 1, null);
        }

        try (KafkaConsumer<String, String> consumer = newConsumer(TOPIC_INVENTORY_EVENTS)) {
            List<ConsumerRecord<String, String>> records = pollForOrderIds(consumer, orderIds, Duration.ofSeconds(20));
            assertThat(records).hasSize(totalOrders);

            long reservedCount = records.stream()
                .map(r -> objectMapper.readTree(r.value()).get("eventType").asString())
                .filter("InventoryReserved"::equals)
                .count();
            long rejectedCount = records.stream()
                .map(r -> objectMapper.readTree(r.value()).get("eventType").asString())
                .filter("InventoryRejected"::equals)
                .count();

            assertThat(reservedCount).isEqualTo(5);
            assertThat(rejectedCount).isEqualTo(5);
        }

        assertThat(stockItemRepository.findById("SKU-RACE").orElseThrow().getAvailableQty()).isZero();
    }

    @Test
    void routesMalformedEventImmediatelyToDltOnSamePartition() throws Exception {
        int targetPartition = 2;
        String badKey = "malformed-key-" + UUID.randomUUID();
        kafkaTemplate.send(new ProducerRecord<>(TOPIC_ORDER_EVENTS, targetPartition, badKey, "{not-valid-json"))
            .get(10, TimeUnit.SECONDS);

        try (KafkaConsumer<String, String> dltConsumer = newConsumer(TOPIC_ORDER_DLT)) {
            List<ConsumerRecord<String, String>> dltRecords = new ArrayList<>();
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                dltConsumer.poll(Duration.ofMillis(150)).forEach(rec -> {
                    if (badKey.equals(rec.key())) {
                        dltRecords.add(rec);
                    }
                });
                return !dltRecords.isEmpty();
            });
            assertThat(dltRecords.getFirst().partition()).isEqualTo(targetPartition);
            assertThat(dltRecords.getFirst().value()).isEqualTo("{not-valid-json");
        }
    }

    @Test
    void actuatorHealthProbesAndPrometheusMetricsAreExposed() throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        HttpResponse<String> liveness = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health/liveness")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(liveness.statusCode()).isEqualTo(200);
        assertThat(liveness.body()).contains("\"UP\"");

        HttpResponse<String> readiness = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health/readiness")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(readiness.statusCode()).isEqualTo(200);
        assertThat(readiness.body()).contains("\"UP\"");

        // Trigger one HTTP request to populate http_server_requests_seconds_bucket
        mockMvc.perform(get("/api/inventory/SKU-PROBE-NONE")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID))
            .andExpect(status().isNotFound());

        HttpResponse<String> prometheus = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(prometheus.statusCode()).isEqualTo(200);
        assertThat(prometheus.body()).contains("http_server_requests_seconds_bucket");
        assertThat(prometheus.body()).contains("outbox_pending_events");
    }

    private void upsertStock(String sku, int qty) throws Exception {
        mockMvc.perform(put("/api/inventory/" + sku)
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"availableQty\": " + qty + "}"))
            .andExpect(status().isOk());
    }

    private void sendOrderCreated(UUID eventId, UUID orderId, String sku, int qty, String traceparent) throws Exception {
        String payload = """
            {
              "eventId": "%s",
              "eventType": "OrderCreated",
              "version": 1,
              "occurredAt": "%s",
              "orderId": "%s",
              "customerId": "%s",
              "sku": "%s",
              "quantity": %d
            }
            """.formatted(eventId, Instant.now().toString(), orderId, CUSTOMER_ID, sku, qty);
        ProducerRecord<String, String> record = new ProducerRecord<>(TOPIC_ORDER_EVENTS, orderId.toString(), payload);
        if (traceparent != null) {
            record.headers().add("traceparent", traceparent.getBytes(StandardCharsets.UTF_8));
        }
        kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);
    }

    private List<ConsumerRecord<String, String>> pollForOrderIds(
            KafkaConsumer<String, String> consumer,
            List<UUID> expectedOrderIds,
            Duration timeout) {
        List<String> keys = expectedOrderIds.stream().map(UUID::toString).toList();
        List<ConsumerRecord<String, String>> matched = new ArrayList<>();
        await().atMost(timeout).pollInterval(Duration.ofMillis(100)).until(() -> {
            consumer.poll(Duration.ofMillis(150)).forEach(rec -> {
                if (keys.contains(rec.key())) {
                    matched.add(rec);
                }
            });
            return matched.size() >= expectedOrderIds.size();
        });
        return matched;
    }

    private JsonNode findByOrderId(List<ConsumerRecord<String, String>> records, UUID orderId) {
        return records.stream()
            .filter(r -> orderId.toString().equals(r.key()))
            .findFirst()
            .map(r -> objectMapper.readTree(r.value()))
            .orElseThrow();
    }
}
