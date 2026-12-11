package com.orderplatform.gateway.security;

/**
 * Thrown when a Bearer JWT is missing, malformed, expired, or fails signature/claim checks.
 */
public class JwtAuthenticationException extends RuntimeException {

    public JwtAuthenticationException(String message) {
        super(message);
    }

    public JwtAuthenticationException(String message, Throwable cause) {
        super(message, cause);
    }
}
