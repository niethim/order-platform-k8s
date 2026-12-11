package com.orderplatform.orderservice.web;

import com.orderplatform.orderservice.exception.ProblemDetailWriter;
import com.orderplatform.orderservice.validation.UuidValidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@RequiredArgsConstructor
public class CustomerIdentityFilter extends OncePerRequestFilter {

    public static final String CUSTOMER_ID_HEADER = "X-Customer-Id";
    public static final String CUSTOMER_ID_ATTR = "com.orderplatform.orderservice.web.CustomerIdentityFilter.CUSTOMER_ID";

    private final ProblemDetailWriter problemDetailWriter;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String rawCustomerId = request.getHeader(CUSTOMER_ID_HEADER);
        if (rawCustomerId == null || rawCustomerId.isBlank()) {
            problemDetailWriter.write(
                    response,
                    request,
                    HttpStatus.UNAUTHORIZED,
                    "urn:problem:unauthorized",
                    "Missing X-Customer-Id header"
            );
            return;
        }
        if (!UuidValidator.isValidStrictUuid(rawCustomerId)) {
            problemDetailWriter.write(
                    response,
                    request,
                    HttpStatus.BAD_REQUEST,
                    "urn:problem:validation-error",
                    "X-Customer-Id must be a valid 36-character UUID"
            );
            return;
        }
        request.setAttribute(CUSTOMER_ID_ATTR, UUID.fromString(rawCustomerId));
        filterChain.doFilter(request, response);
    }
}
