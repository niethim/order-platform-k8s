package com.orderplatform.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "outbox_events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OutboxEvent implements Persistable<UUID> {

    @Id
    private UUID id;

    @Transient
    private boolean isNew = false;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(name = "topic", nullable = false, length = 128)
    private String topic;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "traceparent", length = 128)
    private String traceparent;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    public static OutboxEvent create(
            UUID id,
            UUID aggregateId,
            String topic,
            String eventType,
            String payload,
            String traceparent,
            Instant now
    ) {
        OutboxEvent event = new OutboxEvent();
        event.id = id;
        event.isNew = true;
        event.aggregateId = aggregateId;
        event.topic = topic;
        event.eventType = eventType;
        event.payload = payload;
        event.traceparent = traceparent == null ? "" : traceparent;
        event.createdAt = now.truncatedTo(ChronoUnit.MICROS);
        event.publishedAt = null;
        return event;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    public void markPublished(Instant now) {
        this.publishedAt = now.truncatedTo(ChronoUnit.MICROS);
    }
}
