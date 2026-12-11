package com.orderplatform.inventory.messaging;

/**
 * Signals a permanently invalid or malformed Kafka event that must bypass retries and go directly to .dlt.
 */
public class NonRetryableEventException extends RuntimeException {

    public NonRetryableEventException(String message) {
        super(message);
    }

    public NonRetryableEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
