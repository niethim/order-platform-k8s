package com.orderplatform.gateway.filter;

import com.orderplatform.gateway.config.GatewayProperties;
import com.orderplatform.gateway.error.ProblemDetails;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Injects configurable 500 RFC 9457 faults on /api/** routes while leaving /actuator/** untouched.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class FaultInjectionFilter extends OncePerRequestFilter {

    private final double errorRate;
    private final ObjectMapper objectMapper;
    private final DoubleSupplier randomSupplier;

    @Autowired
    public FaultInjectionFilter(GatewayProperties properties, ObjectMapper objectMapper) {
        this(properties.fault().parsedErrorRate(), objectMapper, () -> ThreadLocalRandom.current().nextDouble());
    }

    FaultInjectionFilter(double errorRate, ObjectMapper objectMapper, DoubleSupplier randomSupplier) {
        this.errorRate = errorRate;
        this.objectMapper = objectMapper;
        this.randomSupplier = randomSupplier;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || (!path.equals("/api") && !path.startsWith("/api/"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (errorRate > 0.0 && (errorRate >= 1.0 || randomSupplier.getAsDouble() < errorRate)) {
            ProblemDetail problem = ProblemDetails.of(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "urn:problem:fault-injected",
                    "Injected gateway fault error",
                    request.getRequestURI());
            response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            objectMapper.writeValue(response.getWriter(), problem);
            return;
        }
        filterChain.doFilter(request, response);
    }
}
