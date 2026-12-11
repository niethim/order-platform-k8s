package com.orderplatform.inventory.service;

import com.orderplatform.inventory.domain.OutboxEvent;
import com.orderplatform.inventory.repository.OutboxRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Periodically claims unpublished outbox rows via FOR UPDATE SKIP LOCKED and publishes them to Kafka.
 */
@Slf4j
@Component
public class OutboxPublisher {

    private static final String TRACEPARENT_HEADER = "traceparent";
    private static final long SEND_TIMEOUT_SECONDS = 5L;

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final TransactionTemplate transactionTemplate;
    private final int batchSize;

    public OutboxPublisher(
            OutboxRepository outboxRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            PlatformTransactionManager transactionManager,
            MeterRegistry meterRegistry,
            @Value("${app.outbox.batch-size:50}") int batchSize) {
        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;

        Gauge.builder("outbox_pending_events", outboxRepository, OutboxRepository::countByPublishedAtIsNull)
            .description("Number of unpublished events waiting in outbox_events")
            .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:250}")
    public void pollAndPublish() {
        publishPendingBatch();
    }

    public int publishPendingBatch() {
        Integer published = transactionTemplate.execute(status -> {
            List<OutboxEvent> batch = outboxRepository.claimUnpublished(batchSize);
            if (batch.isEmpty()) {
                return 0;
            }
            int publishedCount = 0;
            for (OutboxEvent event : batch) {
                if (!sendSync(event)) {
                    break;
                }
                event.markPublished(Instant.now());
                publishedCount++;
            }
            return publishedCount;
        });
        return published != null ? published : 0;
    }

    private boolean sendSync(OutboxEvent event) {
        ProducerRecord<String, String> record = new ProducerRecord<>(
            event.getTopic(),
            event.getAggregateId().toString(),
            event.getPayload()
        );
        if (event.getTraceparent() != null && !event.getTraceparent().isBlank()) {
            record.headers().add(
                TRACEPARENT_HEADER,
                event.getTraceparent().getBytes(StandardCharsets.UTF_8)
            );
        }
        try {
            kafkaTemplate.send(record).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while publishing outbox event {} to Kafka; preserving partial batch", event.getId(), ex);
            return false;
        } catch (Exception ex) {
            log.warn("Failed to publish outbox event {} to Kafka; preserving partial batch", event.getId(), ex);
            return false;
        }
    }
}
