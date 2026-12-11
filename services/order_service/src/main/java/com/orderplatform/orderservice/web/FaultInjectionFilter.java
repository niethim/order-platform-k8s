package com.orderplatform.orderservice.web;

import com.orderplatform.orderservice.config.FaultInjectionProperties;
import com.orderplatform.orderservice.exception.ProblemDetailWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class FaultInjectionFilter extends OncePerRequestFilter {

    private final FaultInjectionProperties faultProperties;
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
        double errorRate = faultProperties.getErrorRate();
        if (errorRate > 0.0 && (errorRate >= 1.0 || ThreadLocalRandom.current().nextDouble() < errorRate)) {
            problemDetailWriter.write(
                    response,
                    request,
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "urn:problem:fault-injected",
                    "Injected fault error"
            );
            return;
        }
        filterChain.doFilter(request, response);
    }
}
