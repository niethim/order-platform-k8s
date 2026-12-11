package com.orderplatform.gateway.routes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

class UpstreamErrorHandlerTest {

    private final UpstreamErrorHandler handler = new UpstreamErrorHandler();

    @Test
    void mapsConnectFailuresTo503() throws Exception {
        assertStatus(new ResourceAccessException("refused", new ConnectException("refused")), HttpStatus.SERVICE_UNAVAILABLE);
        assertStatus(new ResourceAccessException("connect timeout", new HttpConnectTimeoutException("timed out")),
                HttpStatus.SERVICE_UNAVAILABLE);
        assertStatus(new ResourceAccessException("dns", new UnknownHostException("unknown")),
                HttpStatus.SERVICE_UNAVAILABLE);
        assertStatus(new ResourceAccessException("io", new IOException("broken pipe")),
                HttpStatus.SERVICE_UNAVAILABLE);
        assertStatus(new ResourceAccessException("bare"), HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void mapsReadTimeoutsTo504() throws Exception {
        assertStatus(new ResourceAccessException("read timeout", new HttpTimeoutException("timed out")),
                HttpStatus.GATEWAY_TIMEOUT);
        assertStatus(new ResourceAccessException("socket timeout", new SocketTimeoutException("timed out")),
                HttpStatus.GATEWAY_TIMEOUT);
    }

    @Test
    void rethrowsNonUpstreamExceptions() {
        ServerRequest request = ServerRequest.create(
                new MockHttpServletRequest("GET", "/api/orders"),
                List.of(new JacksonJsonHttpMessageConverter()));

        assertThatThrownBy(() -> handler.filter(request, req -> {
            throw new IllegalStateException("unexpected");
        })).isInstanceOf(IllegalStateException.class);
    }

    private void assertStatus(Exception thrown, HttpStatus expectedStatus) throws Exception {
        ServerRequest request = ServerRequest.create(
                new MockHttpServletRequest("GET", "/api/orders"),
                List.of(new JacksonJsonHttpMessageConverter()));

        ServerResponse response = handler.filter(request, req -> {
            throw thrown;
        });

        assertThat(response.statusCode()).isEqualTo(expectedStatus);
        assertThat(response).isInstanceOf(org.springframework.web.servlet.function.EntityResponse.class);
        @SuppressWarnings("unchecked")
        var entityResponse = (org.springframework.web.servlet.function.EntityResponse<ProblemDetail>) response;
        ProblemDetail problem = entityResponse.entity();
        assertThat(problem.getStatus()).isEqualTo(expectedStatus.value());
        assertThat(problem.getInstance().toString()).isEqualTo("/api/orders");
    }
}
