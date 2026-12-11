package com.orderplatform.inventory;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;

/**
 * Shared Testcontainers PostgreSQL 16 and Apache Kafka 4.3.2 base class for Tier 2 integration tests.
 */
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @ServiceConnection
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2");

    static {
        POSTGRES.start();
        KAFKA.start();
        createTopicsForEnv("it1");
        createTopicsForEnv("it2");
        createTopicsForEnv("it3");
        createTopicsForEnv("it4");
    }

    protected static void createTopicsForEnv(String env) {
        try (AdminClient admin = AdminClient.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            List<NewTopic> topics = List.of(
                new NewTopic(env + ".order-events.v1", 3, (short) 1),
                new NewTopic(env + ".order-events.v1.dlt", 3, (short) 1),
                new NewTopic(env + ".inventory-events.v1", 3, (short) 1),
                new NewTopic(env + ".inventory-events.v1.dlt", 3, (short) 1)
            );
            admin.createTopics(topics).all().get(30, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to create Kafka topics for env=" + env, ex);
        }
    }

    protected static KafkaConsumer<String, String> newConsumer(String... topics) {
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
            ConsumerConfig.GROUP_ID_CONFIG, "test-verifier-" + UUID.randomUUID(),
            ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
            ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
            ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()
        ));
        consumer.subscribe(List.of(topics));
        return consumer;
    }

    protected static List<ConsumerRecord<String, String>> pollUntilCount(
            KafkaConsumer<String, String> consumer,
            int expectedCount,
            Duration timeout) {
        List<ConsumerRecord<String, String>> collected = new ArrayList<>();
        await().atMost(timeout).pollInterval(Duration.ofMillis(100)).until(() -> {
            consumer.poll(Duration.ofMillis(150)).forEach(collected::add);
            return collected.size() >= expectedCount;
        });
        return collected;
    }
}
