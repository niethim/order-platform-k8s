package com.orderplatform.inventory;

import com.orderplatform.inventory.api.CustomerIdentityFilter;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "app.env=it2",
    "spring.kafka.consumer.group-id=it2.inventory-service",
    "app.fault.error-rate=1.0",
    "app.fault.consumer-delay-ms=300",
    "app.outbox.poll-interval-ms=100"
})
class InventoryFaultIntegrationTest extends AbstractIntegrationTest {

    private static final String TOPIC_ORDER_EVENTS = "it2.order-events.v1";
    private static final String TOPIC_INVENTORY_EVENTS = "it2.inventory-events.v1";

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void faultErrorRateInjects500OnApiWhileKeepingActuatorHealthy() throws Exception {
        mockMvc.perform(get("/api/inventory/SKU-CHAOS")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, UUID.randomUUID().toString()))
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:problem:chaos-fault-injected"))
            .andExpect(jsonPath("$.title").value("Internal Server Error"))
            .andExpect(jsonPath("$.status").value(500))
            .andExpect(jsonPath("$.detail").value("Injected fault by FAULT_ERROR_RATE"))
            .andExpect(jsonPath("$.instance").value("/api/inventory/SKU-CHAOS"));

        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> liveness = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health/liveness")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(liveness.statusCode()).isEqualTo(200);
        assertThat(liveness.body()).contains("\"UP\"");
    }

    @Test
    void consumerDelayDelaysProcessingWithoutDroppingEvent() throws Exception {
        UUID orderId = UUID.randomUUID();
        String payload = """
            {
              "eventId": "%s",
              "eventType": "OrderCreated",
              "version": 1,
              "occurredAt": "%s",
              "orderId": "%s",
              "customerId": "%s",
              "sku": "SKU-DELAY",
              "quantity": 1
            }
            """.formatted(UUID.randomUUID(), Instant.now().toString(), orderId, UUID.randomUUID());

        long startMs = System.currentTimeMillis();
        kafkaTemplate.send(new ProducerRecord<>(TOPIC_ORDER_EVENTS, orderId.toString(), payload))
            .get(10, TimeUnit.SECONDS);

        try (KafkaConsumer<String, String> consumer = newConsumer(TOPIC_INVENTORY_EVENTS)) {
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                consumer.poll(Duration.ofMillis(150)).forEach(rec -> {
                    if (orderId.toString().equals(rec.key())) {
                        records.add(rec);
                    }
                });
                return !records.isEmpty();
            });
            long elapsedMs = System.currentTimeMillis() - startMs;
            assertThat(elapsedMs).isGreaterThanOrEqualTo(250L);
            assertThat(objectMapper.readTree(records.getFirst().value()).get("eventType").asString())
                .isEqualTo("InventoryRejected");
        }
    }
}
