package com.orderplatform.orderservice.outbox;

import com.orderplatform.orderservice.config.AppProperties;
import com.orderplatform.orderservice.domain.OutboxEvent;
import com.orderplatform.orderservice.repository.OutboxRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxPublisher {

    private static final long SEND_TIMEOUT_SECONDS = 5L;

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final AppProperties appProperties;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    @PostConstruct
    void registerMetrics() {
        Gauge.builder("outbox_pending_events", outboxRepository, OutboxRepository::countByPublishedAtIsNull)
                .description("Number of unpublished outbox events waiting for Kafka dispatch")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:250}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> events = outboxRepository.claimUnpublished(appProperties.getOutbox().getBatchSize());
        for (OutboxEvent event : events) {
            try {
                ProducerRecord<String, String> record = new ProducerRecord<>(
                        event.getTopic(),
                        event.getAggregateId().toString(),
                        event.getPayload()
                );
                if (event.getTraceparent() != null && !event.getTraceparent().isBlank()) {
                    record.headers().add(new RecordHeader(
                            "traceparent",
                            event.getTraceparent().getBytes(StandardCharsets.UTF_8)
                    ));
                }
                kafkaTemplate.send(record).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                event.markPublished(Instant.now(clock));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted while publishing outbox event {}", event.getId());
                break;
            } catch (Exception ex) {
                log.warn("Failed to publish outbox event {} to topic {}: {}",
                        event.getId(), event.getTopic(), ex.getMessage());
                break;
            }
        }
    }
}
