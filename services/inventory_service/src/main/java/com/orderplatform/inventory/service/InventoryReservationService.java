package com.orderplatform.inventory.service;

import com.orderplatform.inventory.domain.OutboxEvent;
import com.orderplatform.inventory.domain.ProcessedEvent;
import com.orderplatform.inventory.messaging.InventoryOutcomeEvent;
import com.orderplatform.inventory.messaging.OrderCreatedEvent;
import com.orderplatform.inventory.repository.OutboxRepository;
import com.orderplatform.inventory.repository.ProcessedEventRepository;
import com.orderplatform.inventory.repository.StockItemRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Atomically deduplicates OrderCreated events, reserves stock when available, and writes the outcome to outbox_events.
 */
@Slf4j
@Service
public class InventoryReservationService {

    public enum ReservationOutcome {
        RESERVED,
        REJECTED,
        DUPLICATE
    }

    private final StockItemRepository stockItemRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final String inventoryEventsTopic;

    public InventoryReservationService(
            StockItemRepository stockItemRepository,
            ProcessedEventRepository processedEventRepository,
            OutboxRepository outboxRepository,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            @Value("${app.kafka.inventory-events-topic}") String inventoryEventsTopic) {
        this.stockItemRepository = stockItemRepository;
        this.processedEventRepository = processedEventRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.inventoryEventsTopic = inventoryEventsTopic;
    }

    public ReservationOutcome reserveForOrder(OrderCreatedEvent event, String traceparent) {
        try {
            return transactionTemplate.execute(status -> reserveInTransaction(event, traceparent));
        } catch (DataIntegrityViolationException ex) {
            // Handle concurrent consumer rebalance race where another worker committed the same event_id first.
            if (processedEventRepository.existsById(event.eventId())) {
                log.info("Ignoring duplicate concurrent eventId={} for orderId={}", event.eventId(), event.orderId());
                return ReservationOutcome.DUPLICATE;
            }
            throw ex;
        }
    }

    private ReservationOutcome reserveInTransaction(OrderCreatedEvent event, String traceparent) {
        if (processedEventRepository.existsById(event.eventId())) {
            log.info("Skipping already processed eventId={} for orderId={}", event.eventId(), event.orderId());
            return ReservationOutcome.DUPLICATE;
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        processedEventRepository.saveAndFlush(new ProcessedEvent(event.eventId(), event.orderId(), now));

        String outcomeType;
        String reason;
        ReservationOutcome result;

        if (!stockItemRepository.existsById(event.sku())) {
            outcomeType = "InventoryRejected";
            reason = "SKU_NOT_FOUND";
            result = ReservationOutcome.REJECTED;
        } else {
            int updated = stockItemRepository.reserveStock(event.sku(), event.quantity(), now);
            if (updated == 1) {
                outcomeType = "InventoryReserved";
                reason = null;
                result = ReservationOutcome.RESERVED;
            } else {
                outcomeType = "InventoryRejected";
                reason = "INSUFFICIENT_STOCK";
                result = ReservationOutcome.REJECTED;
            }
        }

        UUID outboxId = UUID.randomUUID();
        InventoryOutcomeEvent payloadEvent = new InventoryOutcomeEvent(
            outboxId,
            outcomeType,
            1,
            now,
            event.orderId(),
            event.sku(),
            event.quantity(),
            reason
        );
        String payloadJson = objectMapper.writeValueAsString(payloadEvent);
        OutboxEvent outbox = new OutboxEvent(
            outboxId,
            event.orderId(),
            inventoryEventsTopic,
            outcomeType,
            payloadJson,
            traceparent,
            now
        );
        outboxRepository.save(outbox);

        log.info("Processed orderId={} eventId={} sku={} qty={} outcome={} reason={}",
            event.orderId(), event.eventId(), event.sku(), event.quantity(), outcomeType, reason);
        return result;
    }
}
