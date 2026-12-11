package com.orderplatform.orderservice.web;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

@Component
public class TraceContextExtractor {

    private static final int MAX_TRACEPARENT_LENGTH = 128;

    public String extractTraceparent(HttpServletRequest request) {
        String header = request.getHeader("traceparent");
        if (header != null && !header.isBlank() && header.length() <= MAX_TRACEPARENT_LENGTH) {
            return header.trim();
        }
        String traceId = MDC.get("trace_id");
        String spanId = MDC.get("span_id");
        if (traceId != null && !traceId.isBlank() && spanId != null && !spanId.isBlank()) {
            String candidate = "00-" + traceId.trim() + "-" + spanId.trim() + "-01";
            if (candidate.length() <= MAX_TRACEPARENT_LENGTH) {
                return candidate;
            }
        }
        return "";
    }
}
