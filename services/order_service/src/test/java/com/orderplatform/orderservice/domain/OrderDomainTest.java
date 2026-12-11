package com.orderplatform.orderservice.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderDomainTest {

    @Test
    void createConfirmRejectAndTruncateReason() {
        Instant t0 = Instant.parse("2026-12-11T05:30:00.123456789Z");
        Instant t1 = Instant.parse("2026-12-11T05:30:01.654321987Z");
        Order order = Order.createPending(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "idem-1",
                "SKU-100",
                2,
                t0
        );

        assertThat(order.isNew()).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getCreatedAt()).isEqualTo(Instant.parse("2026-12-11T05:30:00.123456Z"));
        order.markNotNew();
        assertThat(order.isNew()).isFalse();

        assertThat(order.confirm(t1)).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(order.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-11T05:30:01.654321Z"));
        assertThat(order.reject("TOO_LATE", t1)).isFalse();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);

        Order order2 = Order.createPending(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "idem-2",
                "SKU-100",
                2,
                t0
        );
        String longReason = "X".repeat(250);
        assertThat(order2.reject(longReason, t1)).isTrue();
        assertThat(order2.getStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(order2.getFailureReason()).hasSize(200);
        assertThat(order2.confirm(t1)).isFalse();

        Order order3 = Order.createPending(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "idem-3",
                "SKU-100",
                2,
                t0
        );
        assertThat(order3.reject("   ", t1)).isTrue();
        assertThat(order3.getFailureReason()).isEqualTo("REJECTED");
    }

    @Test
    void outboxEventTruncatesTimestampsAndHandlesNullTraceparent() {
        Instant t0 = Instant.parse("2026-12-11T05:30:00.123456789Z");
        Instant t1 = Instant.parse("2026-12-11T05:30:02.999999999Z");
        OutboxEvent event = OutboxEvent.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "local.order-events.v1",
                "OrderCreated",
                "{}",
                null,
                t0
        );

        assertThat(event.isNew()).isTrue();
        assertThat(event.getTraceparent()).isEmpty();
        assertThat(event.getCreatedAt()).isEqualTo(Instant.parse("2026-12-11T05:30:00.123456Z"));
        event.markNotNew();
        assertThat(event.isNew()).isFalse();

        event.markPublished(t1);
        assertThat(event.getPublishedAt()).isEqualTo(Instant.parse("2026-12-11T05:30:02.999999Z"));
    }
}
