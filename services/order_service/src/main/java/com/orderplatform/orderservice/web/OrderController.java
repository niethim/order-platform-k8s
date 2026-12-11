package com.orderplatform.orderservice.web;

import com.orderplatform.orderservice.exception.BadRequestException;
import com.orderplatform.orderservice.service.OrderService;
import com.orderplatform.orderservice.service.OrderService.CreateOrderResult;
import com.orderplatform.orderservice.validation.UuidValidator;
import com.orderplatform.orderservice.web.dto.CreateOrderRequest;
import com.orderplatform.orderservice.web.dto.OrderPageResponse;
import com.orderplatform.orderservice.web.dto.OrderResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    private static final Pattern IDEMPOTENCY_KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private final OrderService orderService;
    private final TraceContextExtractor traceContextExtractor;

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
            @RequestAttribute(CustomerIdentityFilter.CUSTOMER_ID_ATTR) UUID customerId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request,
            HttpServletRequest servletRequest
    ) {
        if (idempotencyKey == null || !IDEMPOTENCY_KEY_PATTERN.matcher(idempotencyKey).matches()) {
            throw new BadRequestException("Idempotency-Key must be 1..64 characters matching ^[A-Za-z0-9._-]+$");
        }
        String traceparent = traceContextExtractor.extractTraceparent(servletRequest);
        CreateOrderResult result = orderService.createOrder(customerId, idempotencyKey, request, traceparent);
        HttpStatus status = result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).body(OrderResponse.from(result.order()));
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<OrderResponse> getOrder(
            @RequestAttribute(CustomerIdentityFilter.CUSTOMER_ID_ATTR) UUID customerId,
            @PathVariable String orderId
    ) {
        if (!UuidValidator.isValidStrictUuid(orderId)) {
            throw new BadRequestException("orderId must be a valid 36-character UUID");
        }
        return ResponseEntity.ok(OrderResponse.from(orderService.getOrder(customerId, UUID.fromString(orderId))));
    }

    @GetMapping
    public ResponseEntity<OrderPageResponse> listOrders(
            @RequestAttribute(CustomerIdentityFilter.CUSTOMER_ID_ATTR) UUID customerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        if (page < 0) {
            throw new BadRequestException("page must be >= 0");
        }
        if (size < 1 || size > 100) {
            throw new BadRequestException("size must be between 1 and 100");
        }
        return ResponseEntity.ok(OrderPageResponse.from(orderService.listOrders(customerId, page, size)));
    }
}
