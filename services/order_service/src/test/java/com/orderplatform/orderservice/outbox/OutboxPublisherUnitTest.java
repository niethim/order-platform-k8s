package com.orderplatform.orderservice.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.orderplatform.orderservice.config.AppProperties;
import com.orderplatform.orderservice.domain.OutboxEvent;
import com.orderplatform.orderservice.repository.OutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

class OutboxPublisherUnitTest {

    @Test
    @SuppressWarnings("unchecked")
    void leavesEventsUnpublishedWhenKafkaSendFails() {
        OutboxRepository repo = mock(OutboxRepository.class);
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        AppProperties props = new AppProperties();
        Clock clock = Clock.fixed(Instant.parse("2026-12-11T05:30:00Z"), ZoneOffset.UTC);

        OutboxEvent event1 = OutboxEvent.create(
                UUID.randomUUID(), UUID.randomUUID(), "local.order-events.v1",
                "OrderCreated", "{}", "", clock.instant()
        );
        OutboxEvent event2 = OutboxEvent.create(
                UUID.randomUUID(), UUID.randomUUID(), "local.order-events.v1",
                "OrderCreated", "{}", "00-abc-def-01", clock.instant()
        );
        when(repo.claimUnpublished(50)).thenReturn(List.of(event1, event2));

        CompletableFuture failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("broker down"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(failedFuture);

        OutboxPublisher publisher = new OutboxPublisher(repo, kafkaTemplate, props, clock, new SimpleMeterRegistry());
        publisher.registerMetrics();
        publisher.publishPending();

        assertThat(event1.getPublishedAt()).isNull();
        assertThat(event2.getPublishedAt()).isNull();
    }
}
