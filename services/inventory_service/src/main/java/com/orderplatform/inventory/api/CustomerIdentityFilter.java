package com.orderplatform.inventory.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

/**
 * Enforces presence and strict 36-char UUID format of the X-Customer-Id header on /api/** routes.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class CustomerIdentityFilter extends OncePerRequestFilter {

    public static final String CUSTOMER_ID_HEADER = "X-Customer-Id";

    private final ObjectMapper objectMapper;

    public CustomerIdentityFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader(CUSTOMER_ID_HEADER);
        if (header == null || header.isBlank()) {
            ProblemDetailsSupport.writeProblem(
                response,
                objectMapper,
                HttpStatus.UNAUTHORIZED,
                "urn:problem:unauthorized",
                "Missing X-Customer-Id header",
                request.getRequestURI()
            );
            return;
        }
        if (UuidFormat.parseStrictUuid(header).isEmpty()) {
            ProblemDetailsSupport.writeProblem(
                response,
                objectMapper,
                HttpStatus.BAD_REQUEST,
                "urn:problem:validation-error",
                "X-Customer-Id must be a valid 36-character UUID",
                request.getRequestURI()
            );
            return;
        }
        filterChain.doFilter(request, response);
    }
}
