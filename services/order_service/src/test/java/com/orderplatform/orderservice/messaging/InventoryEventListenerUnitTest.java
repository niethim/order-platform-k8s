package com.orderplatform.orderservice.messaging;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.orderplatform.orderservice.config.FaultInjectionProperties;
import com.orderplatform.orderservice.service.OrderService;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import tools.jackson.databind.ObjectMapper;

class InventoryEventListenerUnitTest {

    @Test
    void handlesOptimisticLockIdempotentlyOnlyWhenOrderIsTerminal() {
        InventoryEventParser parser = new InventoryEventParser(new ObjectMapper());
        OrderService orderService = mock(OrderService.class);
        FaultInjectionProperties faultProps = new FaultInjectionProperties();
        InventoryEventListener listener = new InventoryEventListener(parser, orderService, faultProps);

        UUID orderId = UUID.randomUUID();
        String payload = """
                {"eventId":"%s","eventType":"InventoryReserved","version":1,"orderId":"%s"}
                """.formatted(UUID.randomUUID(), orderId);
        ConsumerRecord<String, String> record = new ConsumerRecord<>("test.inventory-events.v1", 0, 0L, orderId.toString(), payload);

        doThrow(new ObjectOptimisticLockingFailureException("Order", orderId))
                .when(orderService).applyInventoryEvent(any());

        when(orderService.isOrderTerminal(orderId)).thenReturn(true);
        assertThatCode(() -> listener.onMessage(record)).doesNotThrowAnyException();

        when(orderService.isOrderTerminal(orderId)).thenReturn(false);
        assertThatThrownBy(() -> listener.onMessage(record))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }
}
