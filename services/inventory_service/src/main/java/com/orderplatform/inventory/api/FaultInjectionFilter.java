package com.orderplatform.inventory.api;

import com.orderplatform.inventory.config.FaultProperties;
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
import java.util.concurrent.ThreadLocalRandom;

/**
 * Injects probabilistic HTTP 500 faults on /api/** requests while leaving /actuator/** untouched.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class FaultInjectionFilter extends OncePerRequestFilter {

    private final FaultProperties faultProperties;
    private final ObjectMapper objectMapper;

    public FaultInjectionFilter(FaultProperties faultProperties, ObjectMapper objectMapper) {
        this.faultProperties = faultProperties;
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
        double errorRate = faultProperties.getErrorRate();
        if (errorRate > 0.0 && ThreadLocalRandom.current().nextDouble() < errorRate) {
            ProblemDetailsSupport.writeProblem(
                response,
                objectMapper,
                HttpStatus.INTERNAL_SERVER_ERROR,
                "urn:problem:chaos-fault-injected",
                "Injected fault by FAULT_ERROR_RATE",
                request.getRequestURI()
            );
            return;
        }
        filterChain.doFilter(request, response);
    }
}
