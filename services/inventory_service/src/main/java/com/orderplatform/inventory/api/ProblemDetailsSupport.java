package com.orderplatform.inventory.api;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Shared builder and servlet writer for RFC 9457 ProblemDetail responses with all 5 fields populated.
 */
public final class ProblemDetailsSupport {

    private ProblemDetailsSupport() {
    }

    public static ProblemDetail create(
            HttpStatus status,
            String typeUrn,
            String detail,
            String instancePath) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(typeUrn));
        problem.setTitle(status.getReasonPhrase());
        problem.setInstance(URI.create(instancePath));
        return problem;
    }

    public static void writeProblem(
            HttpServletResponse response,
            ObjectMapper objectMapper,
            HttpStatus status,
            String typeUrn,
            String detail,
            String instancePath) throws IOException {
        ProblemDetail problem = create(status, typeUrn, detail, instancePath);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(problem));
    }
}
