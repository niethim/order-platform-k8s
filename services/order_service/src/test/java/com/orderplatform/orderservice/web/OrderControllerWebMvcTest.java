package com.orderplatform.orderservice.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.orderplatform.orderservice.domain.Order;
import com.orderplatform.orderservice.exception.IdempotencyConflictException;
import com.orderplatform.orderservice.exception.OrderNotFoundException;
import com.orderplatform.orderservice.exception.ProblemDetailWriter;
import com.orderplatform.orderservice.service.OrderService;
import com.orderplatform.orderservice.service.OrderService.CreateOrderResult;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderController.class)
@Import({ProblemDetailWriter.class, TraceContextExtractor.class})
class OrderControllerWebMvcTest {

    private static final UUID CUSTOMER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OrderService orderService;

    @Test
    void returns401ProblemDetailWhenCustomerIdMissing() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-100\",\"quantity\":1}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:unauthorized"))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/api/orders"));
    }

    @Test
    void returns400ProblemDetailWhenCustomerIdIsShortenedUuid() throws Exception {
        mockMvc.perform(get("/api/orders")
                        .header("X-Customer-Id", "1-2-3-4-5"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:validation-error"))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/api/orders"));
    }

    @Test
    void returns400ProblemDetailForInvalidIdempotencyKeyAndBody() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", CUSTOMER_ID.toString())
                        .header("Idempotency-Key", "bad key with spaces")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-100\",\"quantity\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", CUSTOMER_ID.toString())
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"bad\",\"quantity\":101}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:validation-error"))
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", CUSTOMER_ID.toString())
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void returns400ForInvalidOrderIdAndPaginationAnd404And405() throws Exception {
        mockMvc.perform(get("/api/orders/1-2-3-4-5")
                        .header("X-Customer-Id", CUSTOMER_ID.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(get("/api/orders?page=-1&size=20")
                        .header("X-Customer-Id", CUSTOMER_ID.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(get("/api/orders?page=0&size=101")
                        .header("X-Customer-Id", CUSTOMER_ID.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(get("/api/orders?page=abc")
                        .header("X-Customer-Id", CUSTOMER_ID.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));

        UUID missingId = UUID.randomUUID();
        when(orderService.getOrder(CUSTOMER_ID, missingId)).thenThrow(new OrderNotFoundException("not found"));
        mockMvc.perform(get("/api/orders/" + missingId)
                        .header("X-Customer-Id", CUSTOMER_ID.toString()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:not-found"))
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(delete("/api/orders/" + missingId)
                        .header("X-Customer-Id", CUSTOMER_ID.toString()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405));
    }

    @Test
    void returns202OnCreate200OnReplayAnd409OnConflict() throws Exception {
        UUID orderId = UUID.randomUUID();
        Order order = Order.createPending(
                orderId, CUSTOMER_ID, "idem-1", "SKU-100", 2, Instant.parse("2026-12-11T05:30:00.123456Z")
        );

        when(orderService.createOrder(eq(CUSTOMER_ID), eq("idem-1"), any(), any()))
                .thenReturn(new CreateOrderResult(order, true))
                .thenReturn(new CreateOrderResult(order, false))
                .thenThrow(new IdempotencyConflictException("conflict"));

        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", CUSTOMER_ID.toString())
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-100\",\"quantity\":2}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-11T05:30:00.123456Z"));

        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", CUSTOMER_ID.toString())
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-100\",\"quantity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()));

        mockMvc.perform(post("/api/orders")
                        .header("X-Customer-Id", CUSTOMER_ID.toString())
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-200\",\"quantity\":2}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:idempotency-conflict"))
                .andExpect(jsonPath("$.status").value(409));

        when(orderService.listOrders(CUSTOMER_ID, 0, 20))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));
        mockMvc.perform(get("/api/orders")
                        .header("X-Customer-Id", CUSTOMER_ID.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }
}
