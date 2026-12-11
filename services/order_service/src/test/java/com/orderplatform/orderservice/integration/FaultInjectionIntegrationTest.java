package com.orderplatform.orderservice.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.orderplatform.orderservice.domain.Order;
import com.orderplatform.orderservice.domain.OrderStatus;
import com.orderplatform.orderservice.repository.OrderRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.fault.error-rate=1.0",
        "app.fault.consumer-delay-ms=350"
})
class FaultInjectionIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrderRepository orderRepository;

    @Test
    void injects500OnApiWhileSkippingActuatorAndDelaysKafkaConsumer() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", UUID.randomUUID().toString())
                        .header("Idempotency-Key", "fault-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-FAULT\",\"quantity\":1}"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:fault-injected"))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/api/orders"));

        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        // Seed a pending order directly, send InventoryReserved, and verify >= 350ms consumer delay
        UUID orderId = UUID.randomUUID();
        Order order = Order.createPending(
                orderId, UUID.randomUUID(), "delay-" + orderId, "SKU-DELAY", 1, Instant.now()
        );
        orderRepository.saveAndFlush(order);

        long startNanos = System.nanoTime();
        try (KafkaProducer<String, String> producer = createTestProducer()) {
            String eventJson = """
                    {
                      "eventId": "%s",
                      "eventType": "InventoryReserved",
                      "version": 1,
                      "orderId": "%s"
                    }
                    """.formatted(UUID.randomUUID(), orderId);
            producer.send(new ProducerRecord<>(INVENTORY_EVENTS_TOPIC, orderId.toString(), eventJson)).get();
        }

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            Order updated = orderRepository.findById(orderId).orElseThrow();
            assertThat(updated.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        });
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
        assertThat(elapsedMs).isGreaterThanOrEqualTo(350L);
    }
}
