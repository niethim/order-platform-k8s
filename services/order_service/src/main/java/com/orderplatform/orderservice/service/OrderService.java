package com.orderplatform.orderservice.service;

import com.orderplatform.orderservice.config.AppProperties;
import com.orderplatform.orderservice.domain.Order;
import com.orderplatform.orderservice.domain.OrderStatus;
import com.orderplatform.orderservice.domain.OutboxEvent;
import com.orderplatform.orderservice.exception.IdempotencyConflictException;
import com.orderplatform.orderservice.exception.OrderNotFoundException;
import com.orderplatform.orderservice.messaging.InventoryEvent;
import com.orderplatform.orderservice.messaging.InventoryEventParser;
import com.orderplatform.orderservice.repository.OrderRepository;
import com.orderplatform.orderservice.repository.OutboxRepository;
import com.orderplatform.orderservice.web.dto.CreateOrderRequest;
import com.orderplatform.orderservice.web.dto.OrderResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OutboxRepository outboxRepository;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate writeTxTemplate;
    private final TransactionTemplate readTxTemplate;

    public OrderService(
            OrderRepository orderRepository,
            OutboxRepository outboxRepository,
            AppProperties appProperties,
            ObjectMapper objectMapper,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.orderRepository = orderRepository;
        this.outboxRepository = outboxRepository;
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.clock = clock;

        this.writeTxTemplate = new TransactionTemplate(transactionManager);
        this.writeTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.readTxTemplate = new TransactionTemplate(transactionManager);
        this.readTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTxTemplate.setReadOnly(true);
    }

    public CreateOrderResult createOrder(
            UUID customerId,
            String idempotencyKey,
            CreateOrderRequest request,
            String traceparent
    ) {
        try {
            Order created = writeTxTemplate.execute(status -> persistOrderAndOutbox(
                    customerId, idempotencyKey, request, traceparent
            ));
            return new CreateOrderResult(created, true);
        } catch (DataIntegrityViolationException ex) {
            Optional<Order> existingOpt = readTxTemplate.execute(
                    status -> orderRepository.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
            );
            if (existingOpt != null && existingOpt.isPresent()) {
                Order existing = existingOpt.get();
                if (existing.getSku().equals(request.sku()) && existing.getQuantity() == request.quantity()) {
                    return new CreateOrderResult(existing, false);
                }
                throw new IdempotencyConflictException(
                        "Idempotency-Key already used with different sku or quantity"
                );
            }
            throw ex;
        }
    }

    private Order persistOrderAndOutbox(
            UUID customerId,
            String idempotencyKey,
            CreateOrderRequest request,
            String traceparent
    ) {
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        UUID orderId = UUID.randomUUID();
        Order order = Order.createPending(
                orderId,
                customerId,
                idempotencyKey,
                request.sku(),
                request.quantity(),
                now
        );
        Order savedOrder = orderRepository.saveAndFlush(order);

        UUID eventId = UUID.randomUUID();
        OrderCreatedPayload payload = new OrderCreatedPayload(
                eventId,
                "OrderCreated",
                1,
                now,
                orderId,
                customerId,
                request.sku(),
                request.quantity()
        );
        String payloadJson = objectMapper.writeValueAsString(payload);
        OutboxEvent outboxEvent = OutboxEvent.create(
                eventId,
                orderId,
                appProperties.getKafka().getOrderEventsTopic(),
                "OrderCreated",
                payloadJson,
                traceparent,
                now
        );
        outboxRepository.saveAndFlush(outboxEvent);
        return savedOrder;
    }

    @Transactional(readOnly = true)
    public Order getOrder(UUID customerId, UUID orderId) {
        return orderRepository.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> new OrderNotFoundException("Order not found: " + orderId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<OrderResponse> listOrders(UUID customerId, int page, int size) {
        PageRequest pageable = PageRequest.of(
                page,
                size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))
        );
        return orderRepository.findByCustomerId(customerId, pageable).map(OrderResponse::from);
    }

    @Transactional
    public void applyInventoryEvent(InventoryEvent event) {
        Order order = orderRepository.findById(event.orderId())
                .orElseThrow(() -> new IllegalStateException("Order not found for inventory event: " + event.orderId()));

        if (order.getStatus() != OrderStatus.PENDING) {
            log.info("Order {} already in status {}; skipping event {}",
                    order.getId(), order.getStatus(), event.eventId());
            return;
        }

        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        if (InventoryEventParser.EVENT_RESERVED.equals(event.eventType())) {
            order.confirm(now);
        } else {
            order.reject(event.reason(), now);
        }
        orderRepository.saveAndFlush(order);
    }

    @Transactional(readOnly = true)
    public boolean isOrderTerminal(UUID orderId) {
        return orderRepository.findById(orderId)
                .map(order -> order.getStatus() != OrderStatus.PENDING)
                .orElse(false);
    }

    public record CreateOrderResult(Order order, boolean created) {
    }

    private record OrderCreatedPayload(
            UUID eventId,
            String eventType,
            int version,
            Instant occurredAt,
            UUID orderId,
            UUID customerId,
            String sku,
            int quantity
    ) {
    }
}
