package com.orderplatform.gateway.security;

/**
 * Authenticated caller identity extracted from verified JWT claims.
 */
public record VerifiedPrincipal(String customerId, String email) {
}
