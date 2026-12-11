package com.orderplatform.orderservice.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderplatform.orderservice.exception.GlobalExceptionHandler;
import com.orderplatform.orderservice.exception.ProblemDetailWriter;
import jakarta.validation.ConstraintViolationException;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import tools.jackson.databind.ObjectMapper;

class TraceContextAndExceptionUnitTest {

    private final TraceContextExtractor extractor = new TraceContextExtractor();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(new ProblemDetailWriter(new ObjectMapper()));

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void extractsTraceparentFromHeaderOrMdcOrEmpty() {
        MockHttpServletRequest withHeader = new MockHttpServletRequest();
        withHeader.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        assertThat(extractor.extractTraceparent(withHeader))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

        MockHttpServletRequest withoutHeader = new MockHttpServletRequest();
        assertThat(extractor.extractTraceparent(withoutHeader)).isEmpty();

        MDC.put("trace_id", "4bf92f3577b34da6a3ce929d0e0e4736");
        MDC.put("span_id", "00f067aa0ba902b7");
        assertThat(extractor.extractTraceparent(withoutHeader))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    }

    @Test
    void handlesAdditionalExceptionTypesWithRfc9457ProblemDetail() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");

        ResponseEntity<ProblemDetail> missingParam = handler.handleMissingParam(
                new MissingServletRequestParameterException("page", "int"), request);
        assertThat(missingParam.getStatusCode().value()).isEqualTo(400);
        assertThat(missingParam.getBody().getType().toString()).isEqualTo("urn:problem:validation-error");

        ResponseEntity<ProblemDetail> unsupportedMedia = handler.handleUnsupportedMediaType(
                new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, java.util.List.of(MediaType.APPLICATION_JSON)),
                request);
        assertThat(unsupportedMedia.getStatusCode().value()).isEqualTo(415);

        ResponseEntity<ProblemDetail> constraint = handler.handleConstraintViolation(
                new ConstraintViolationException("invalid", Set.of()), request);
        assertThat(constraint.getStatusCode().value()).isEqualTo(400);

        ResponseEntity<ProblemDetail> internal = handler.handleUnexpected(new RuntimeException("boom"), request);
        assertThat(internal.getStatusCode().value()).isEqualTo(500);
        assertThat(internal.getBody().getDetail()).isEqualTo("An internal error occurred");
    }
}
