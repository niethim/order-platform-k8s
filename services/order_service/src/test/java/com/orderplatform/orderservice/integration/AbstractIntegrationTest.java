package com.orderplatform.orderservice.integration;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

public abstract class AbstractIntegrationTest {

    protected static final String ORDER_EVENTS_TOPIC = "test.order-events.v1";
    protected static final String ORDER_EVENTS_DLT_TOPIC = "test.order-events.v1.dlt";
    protected static final String INVENTORY_EVENTS_TOPIC = "test.inventory-events.v1";
    protected static final String INVENTORY_EVENTS_DLT_TOPIC = "test.inventory-events.v1.dlt";

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("orders_db")
            .withUsername("order_svc")
            .withPassword("order_svc");

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2");

    static {
        POSTGRES.start();
        KAFKA.start();
        createTopics();
    }

    private static void createTopics() {
        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()
        ))) {
            List<NewTopic> topics = List.of(
                    new NewTopic(ORDER_EVENTS_TOPIC, 3, (short) 1),
                    new NewTopic(ORDER_EVENTS_DLT_TOPIC, 3, (short) 1),
                    new NewTopic(INVENTORY_EVENTS_TOPIC, 3, (short) 1),
                    new NewTopic(INVENTORY_EVENTS_DLT_TOPIC, 3, (short) 1)
            );
            admin.createTopics(topics).all().get(30, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to create test Kafka topics", ex);
        }
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("app.env", () -> "test");
        registry.add("app.kafka.order-events-topic", () -> ORDER_EVENTS_TOPIC);
        registry.add("app.kafka.inventory-events-topic", () -> INVENTORY_EVENTS_TOPIC);
        registry.add("spring.kafka.consumer.group-id", () -> "test.order-service");
        registry.add("app.outbox.poll-interval-ms", () -> "150");
        registry.add(
                "spring.jpa.properties.hibernate.session_factory.statement_inspector",
                () -> RecordingStatementInspector.class.getName()
        );
    }

    protected KafkaProducer<String, String> createTestProducer() {
        return new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class
        ));
    }

    protected KafkaConsumer<String, String> createTestConsumer(String topic) {
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-verifier-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class
        ));
        consumer.subscribe(List.of(topic));
        // Trigger initial partition assignment so records produced next are visible immediately.
        consumer.poll(Duration.ofMillis(200));
        return consumer;
    }
}
