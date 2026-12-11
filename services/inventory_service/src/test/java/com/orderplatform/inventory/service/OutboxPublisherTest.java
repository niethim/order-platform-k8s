package com.orderplatform.inventory.service;

import com.orderplatform.inventory.domain.OutboxEvent;
import com.orderplatform.inventory.repository.OutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxPublisherTest {

    @SuppressWarnings("unchecked")
    @Test
    void preservesPartialBatchProgressAndBreaksOnKafkaSendFailure() {
        OutboxRepository outboxRepository = mock(OutboxRepository.class);
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());

        OutboxEvent e1 = new OutboxEvent(
            UUID.randomUUID(), UUID.randomUUID(), "local.inventory-events.v1",
            "InventoryReserved", "{\"seq\":1}", null, Instant.now());
        OutboxEvent e2 = new OutboxEvent(
            UUID.randomUUID(), UUID.randomUUID(), "local.inventory-events.v1",
            "InventoryReserved", "{\"seq\":2}", null, Instant.now().plusMillis(1));
        OutboxEvent e3 = new OutboxEvent(
            UUID.randomUUID(), UUID.randomUUID(), "local.inventory-events.v1",
            "InventoryReserved", "{\"seq\":3}", null, Instant.now().plusMillis(2));

        when(outboxRepository.claimUnpublished(50)).thenReturn(List.of(e1, e2, e3));

        CompletableFuture<SendResult<String, String>> okFuture = CompletableFuture.completedFuture(null);
        CompletableFuture<SendResult<String, String>> failedFuture =
            CompletableFuture.failedFuture(new RuntimeException("broker down"));

        when(kafkaTemplate.send(any(ProducerRecord.class)))
            .thenReturn(okFuture)
            .thenReturn(failedFuture);

        OutboxPublisher publisher = new OutboxPublisher(
            outboxRepository, kafkaTemplate, txManager, new SimpleMeterRegistry(), 50);

        int published = publisher.publishPendingBatch();

        assertThat(published).isEqualTo(1);
        assertThat(e1.getPublishedAt()).isNotNull();
        assertThat(e2.getPublishedAt()).isNull();
        assertThat(e3.getPublishedAt()).isNull();
        verify(kafkaTemplate, times(2)).send(any(ProducerRecord.class));
        verify(txManager, times(1)).commit(any());
    }
}
