package com.orderplatform.orderservice.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.orderplatform.orderservice.domain.Order;
import com.orderplatform.orderservice.domain.OrderStatus;
import com.orderplatform.orderservice.domain.OutboxEvent;
import com.orderplatform.orderservice.repository.OrderRepository;
import com.orderplatform.orderservice.repository.OutboxRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@AutoConfigureMetrics
class OrderServiceIntegrationTest extends AbstractIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void persistableExecutesDirectInsertWithoutExtraSelect() throws Exception {
        UUID customerId = UUID.randomUUID();
        RecordingStatementInspector.clear();

        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", customerId.toString())
                        .header("Idempotency-Key", "direct-insert-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-PERSIST\",\"quantity\":1}"))
                .andExpect(status().isAccepted());

        List<String> sqls = RecordingStatementInspector.getStatements();
        assertThat(sqls)
                .hasSize(2)
                .noneMatch(sql -> sql.toLowerCase().startsWith("select"));
        assertThat(sqls.get(0).toLowerCase()).contains("insert into orders");
        assertThat(sqls.get(1).toLowerCase()).contains("insert into outbox_events");
    }

    @Test
    void postOrderWritesOrderAndOutboxAtomicallyAndReplaysOrConflicts() throws Exception {
        UUID customerA = UUID.randomUUID();
        UUID customerB = UUID.randomUUID();
        String idemKey = "idem-" + UUID.randomUUID();
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        MvcResult createResult = mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", customerA.toString())
                        .header("Idempotency-Key", idemKey)
                        .header("traceparent", traceparent)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-100\",\"quantity\":2}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.customerId").value(customerA.toString()))
                .andExpect(jsonPath("$.sku").value("SKU-100"))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(createResult.getResponse().getContentAsString());
        UUID orderId = UUID.fromString(createdJson.get("orderId").stringValue());

        Order savedOrder = orderRepository.findById(orderId).orElseThrow();
        assertThat(savedOrder.getStatus()).isEqualTo(OrderStatus.PENDING);

        List<OutboxEvent> outboxEvents = outboxRepository.findAll().stream()
                .filter(e -> e.getAggregateId().equals(orderId))
                .toList();
        assertThat(outboxEvents).hasSize(1);
        OutboxEvent outbox = outboxEvents.getFirst();
        assertThat(outbox.getTopic()).isEqualTo(ORDER_EVENTS_TOPIC);
        assertThat(outbox.getEventType()).isEqualTo("OrderCreated");
        assertThat(outbox.getTraceparent()).isEqualTo(traceparent);

        JsonNode eventPayload = objectMapper.readTree(outbox.getPayload());
        assertThat(eventPayload.get("eventType").stringValue()).isEqualTo("OrderCreated");
        assertThat(eventPayload.get("version").intValue()).isEqualTo(1);
        assertThat(eventPayload.get("orderId").stringValue()).isEqualTo(orderId.toString());
        assertThat(eventPayload.get("customerId").stringValue()).isEqualTo(customerA.toString());
        assertThat(eventPayload.get("sku").stringValue()).isEqualTo("SKU-100");
        assertThat(eventPayload.get("quantity").intValue()).isEqualTo(2);

        // Exact replay -> 200 OK with 0 extra rows
        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", customerA.toString())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-100\",\"quantity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()));

        assertThat(outboxRepository.findAll().stream()
                .filter(e -> e.getAggregateId().equals(orderId))
                .count()).isEqualTo(1);

        // Payload mismatch -> 409 Conflict RFC 9457
        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", customerA.toString())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-100\",\"quantity\":5}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:idempotency-conflict"))
                .andExpect(jsonPath("$.title").value("Conflict"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/api/orders"));

        // Different customer with same Idempotency-Key -> 202 Accepted
        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", customerB.toString())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-100\",\"quantity\":2}"))
                .andExpect(status().isAccepted());
    }

    @Test
    void concurrentIdempotencyRaceCreatesSingleOrderAndOutbox() throws Exception {
        UUID customerId = UUID.randomUUID();
        String idemKey = "race-" + UUID.randomUUID();
        int threads = 8;

        HttpClient httpClient = HttpClient.newHttpClient();
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    startGate.await();
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/api/orders"))
                            .header("Content-Type", "application/json")
                            .header("X-Customer-Id", customerId.toString())
                            .header("Idempotency-Key", idemKey)
                            .POST(HttpRequest.BodyPublishers.ofString("{\"sku\":\"SKU-RACE\",\"quantity\":3}"))
                            .build();
                    return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                }));
            }
            startGate.countDown();

            int createdCount = 0;
            int replayCount = 0;
            UUID expectedOrderId = null;

            for (Future<HttpResponse<String>> future : futures) {
                HttpResponse<String> response = future.get();
                if (response.statusCode() == 202) {
                    createdCount++;
                } else if (response.statusCode() == 200) {
                    replayCount++;
                } else {
                    throw new AssertionError("Unexpected status " + response.statusCode() + ": " + response.body());
                }
                UUID orderId = UUID.fromString(objectMapper.readTree(response.body()).get("orderId").stringValue());
                if (expectedOrderId == null) {
                    expectedOrderId = orderId;
                } else {
                    assertThat(orderId).isEqualTo(expectedOrderId);
                }
            }

            assertThat(createdCount).isEqualTo(1);
            assertThat(replayCount).isEqualTo(threads - 1);

            UUID finalOrderId = expectedOrderId;
            assertThat(orderRepository.findByCustomerIdAndIdempotencyKey(customerId, idemKey)).isPresent();
            assertThat(outboxRepository.findAll().stream()
                    .filter(e -> e.getAggregateId().equals(finalOrderId))
                    .count()).isEqualTo(1);
        }
    }

    @Test
    void getOrderScopingAndPaginatedListing() throws Exception {
        UUID customerA = UUID.randomUUID();
        UUID customerB = UUID.randomUUID();
        List<UUID> createdIds = new ArrayList<>();

        for (int i = 0; i < 3; i++) {
            MvcResult res = mockMvc.perform(post("/api/orders")
                            .header("X-Customer-Id", customerA.toString())
                            .header("Idempotency-Key", "page-" + i + "-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sku\":\"SKU-PAGE\",\"quantity\":" + (i + 1) + "}"))
                    .andExpect(status().isAccepted())
                    .andReturn();
            createdIds.add(UUID.fromString(
                    objectMapper.readTree(res.getResponse().getContentAsString()).get("orderId").stringValue()
            ));
        }

        UUID firstOrderId = createdIds.getFirst();
        mockMvc.perform(get("/api/orders/" + firstOrderId)
                        .header("X-Customer-Id", customerA.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(firstOrderId.toString()));

        // Cross-customer access -> 404 RFC 9457
        mockMvc.perform(get("/api/orders/" + firstOrderId)
                        .header("X-Customer-Id", customerB.toString()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));

        // Paginated query sorted createdAt DESC
        mockMvc.perform(get("/api/orders?page=0&size=2")
                        .header("X-Customer-Id", customerA.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].orderId").value(createdIds.get(2).toString()));

        // Unknown route -> 404 RFC 9457 with all 5 fields
        mockMvc.perform(get("/unknown-route"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").isNotEmpty())
                .andExpect(jsonPath("$.title").value("Not Found"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/unknown-route"));
    }

    @Test
    void outboxPublisherDispatchesOrderCreatedWithTraceparentAndMarksPublished() throws Exception {
        UUID customerId = UUID.randomUUID();
        String traceparent = "00-11112222333344445555666677778888-9999aaaabbbbcccc-01";

        try (KafkaConsumer<String, String> consumer = createTestConsumer(ORDER_EVENTS_TOPIC)) {
            MvcResult res = mockMvc.perform(post("/api/orders")
                            .header("X-Customer-Id", customerId.toString())
                            .header("Idempotency-Key", "outbox-" + UUID.randomUUID())
                            .header("traceparent", traceparent)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sku\":\"SKU-OUTBOX\",\"quantity\":4}"))
                    .andExpect(status().isAccepted())
                    .andReturn();
            UUID orderId = UUID.fromString(
                    objectMapper.readTree(res.getResponse().getContentAsString()).get("orderId").stringValue()
            );

            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                List<OutboxEvent> rows = outboxRepository.findAll().stream()
                        .filter(e -> e.getAggregateId().equals(orderId))
                        .toList();
                assertThat(rows).hasSize(1);
                assertThat(rows.getFirst().getPublishedAt()).isNotNull();
            });

            ConsumerRecord<String, String> found = awaitRecordByKey(consumer, orderId.toString());
            assertThat(found.key()).isEqualTo(orderId.toString());

            Header tpHeader = found.headers().lastHeader("traceparent");
            assertThat(tpHeader).isNotNull();
            assertThat(new String(tpHeader.value(), StandardCharsets.UTF_8)).isEqualTo(traceparent);

            JsonNode json = objectMapper.readTree(found.value());
            assertThat(json.get("eventType").stringValue()).isEqualTo("OrderCreated");
            assertThat(json.get("orderId").stringValue()).isEqualTo(orderId.toString());
        }
    }

    @Test
    void sagaCompletesConfirmedAndRejectedAndHandlesVersionConflict() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID order1 = createOrderViaHttp(customerId, "saga-ok-" + UUID.randomUUID());
        UUID order2 = createOrderViaHttp(customerId, "saga-rej-" + UUID.randomUUID());

        try (KafkaProducer<String, String> producer = createTestProducer()) {
            String reservedJson = """
                    {
                      "eventId": "%s",
                      "eventType": "InventoryReserved",
                      "version": 1,
                      "occurredAt": "2026-12-11T05:30:00.250000Z",
                      "orderId": "%s",
                      "sku": "SKU-SAGA",
                      "quantity": 1,
                      "reason": null
                    }
                    """.formatted(UUID.randomUUID(), order1);
            producer.send(new ProducerRecord<>(INVENTORY_EVENTS_TOPIC, order1.toString(), reservedJson)).get();

            String rejectedJson = """
                    {
                      "eventId": "%s",
                      "eventType": "InventoryRejected",
                      "version": 1,
                      "occurredAt": "2026-12-11T05:30:00.250000Z",
                      "orderId": "%s",
                      "sku": "SKU-SAGA",
                      "quantity": 1,
                      "reason": "INSUFFICIENT_STOCK"
                    }
                    """.formatted(UUID.randomUUID(), order2);
            producer.send(new ProducerRecord<>(INVENTORY_EVENTS_TOPIC, order2.toString(), rejectedJson)).get();

            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                Order o1 = orderRepository.findById(order1).orElseThrow();
                Order o2 = orderRepository.findById(order2).orElseThrow();
                assertThat(o1.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
                assertThat(o1.getFailureReason()).isNull();
                assertThat(o2.getStatus()).isEqualTo(OrderStatus.REJECTED);
                assertThat(o2.getFailureReason()).isEqualTo("INSUFFICIENT_STOCK");
            });

            // Duplicate terminal event should be ignored cleanly
            String duplicateReserved = """
                    {
                      "eventId": "%s",
                      "eventType": "InventoryReserved",
                      "version": 1,
                      "orderId": "%s"
                    }
                    """.formatted(UUID.randomUUID(), order1);
            producer.send(new ProducerRecord<>(INVENTORY_EVENTS_TOPIC, order1.toString(), duplicateReserved)).get();
        }

        // Verify JPA @Version optimistic locking rejects stale updates
        UUID order3 = createOrderViaHttp(customerId, "opt-lock-" + UUID.randomUUID());
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Order copy1 = tx.execute(s -> orderRepository.findById(order3).orElseThrow());
        Order copy2 = tx.execute(s -> orderRepository.findById(order3).orElseThrow());

        tx.executeWithoutResult(s -> {
            copy1.confirm(java.time.Instant.now());
            orderRepository.saveAndFlush(copy1);
        });

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            copy2.reject("STALE_UPDATE", java.time.Instant.now());
            orderRepository.saveAndFlush(copy2);
        })).isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void kafkaConsumerRoutesMalformedAndExhaustedEventsToDltPreservingPartition() throws Exception {
        try (KafkaConsumer<String, String> dltConsumer = createTestConsumer(INVENTORY_EVENTS_DLT_TOPIC);
             KafkaProducer<String, String> producer = createTestProducer()) {

            String malformedKey = "malformed-" + UUID.randomUUID();
            producer.send(new ProducerRecord<>(INVENTORY_EVENTS_TOPIC, 2, malformedKey, "{not-valid-json")).get();

            ConsumerRecord<String, String> malformedDlt = awaitRecordByKey(dltConsumer, malformedKey);
            assertThat(malformedDlt.partition()).isEqualTo(2);
            assertThat(malformedDlt.value()).isEqualTo("{not-valid-json");

            // Transient failure: valid event for missing orderId retries 3x and routes to .dlt on partition 1
            UUID missingOrderId = UUID.randomUUID();
            String missingOrderPayload = """
                    {
                      "eventId": "%s",
                      "eventType": "InventoryReserved",
                      "version": 1,
                      "orderId": "%s"
                    }
                    """.formatted(UUID.randomUUID(), missingOrderId);
            producer.send(new ProducerRecord<>(INVENTORY_EVENTS_TOPIC, 1, missingOrderId.toString(), missingOrderPayload)).get();

            ConsumerRecord<String, String> exhaustedDlt = awaitRecordByKey(dltConsumer, missingOrderId.toString());
            assertThat(exhaustedDlt.partition()).isEqualTo(1);
            assertThat(exhaustedDlt.key()).isEqualTo(missingOrderId.toString());
        }
    }

    @Test
    void actuatorProbesAndPrometheusMetricsExposed() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        // Trigger one HTTP request so http_server_requests histogram is recorded
        mockMvc.perform(get("/api/orders").header("X-Customer-Id", UUID.randomUUID().toString()))
                .andExpect(status().isOk());

        MvcResult promResult = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn();
        String body = promResult.getResponse().getContentAsString();
        assertThat(body).contains("http_server_requests_seconds_bucket");
        assertThat(body).contains("outbox_pending_events");
    }

    private UUID createOrderViaHttp(UUID customerId, String idempotencyKey) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", customerId.toString())
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-SAGA\",\"quantity\":1}"))
                .andExpect(status().isAccepted())
                .andReturn();
        return UUID.fromString(
                objectMapper.readTree(res.getResponse().getContentAsString()).get("orderId").stringValue()
        );
    }

    private ConsumerRecord<String, String> awaitRecordByKey(
            KafkaConsumer<String, String> consumer,
            String key
    ) {
        final ConsumerRecord<String, String>[] matched = new ConsumerRecord[1];
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(250));
            for (ConsumerRecord<String, String> rec : records) {
                if (key.equals(rec.key())) {
                    matched[0] = rec;
                    return true;
                }
            }
            return false;
        });
        return matched[0];
    }
}
