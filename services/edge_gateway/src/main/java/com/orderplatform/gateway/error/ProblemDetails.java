package com.orderplatform.gateway.error;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * Factory for RFC 9457 ProblemDetail payloads with all five frozen fields populated.
 */
public final class ProblemDetails {

    private ProblemDetails() {
    }

    public static ProblemDetail of(HttpStatus status, String type, String detail, String instance) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(type));
        problem.setTitle(status.getReasonPhrase());
        problem.setInstance(URI.create(instance != null && !instance.isBlank() ? instance : "/"));
        return problem;
    }
}
