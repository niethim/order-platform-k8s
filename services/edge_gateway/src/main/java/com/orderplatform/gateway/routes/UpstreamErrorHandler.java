package com.orderplatform.gateway.routes;

import com.orderplatform.gateway.error.ProblemDetails;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Translates upstream connection and timeout failures into RFC 9457 503/504 responses.
 */
@Component
public class UpstreamErrorHandler implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    private static final Logger log = LoggerFactory.getLogger(UpstreamErrorHandler.class);

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {
        try {
            return next.handle(request);
        } catch (Exception ex) {
            HttpStatus status = classifyStatus(ex);
            if (status == null) {
                throw ex;
            }
            String type = status == HttpStatus.GATEWAY_TIMEOUT
                    ? "urn:problem:gateway-timeout"
                    : "urn:problem:service-unavailable";
            String detail = status == HttpStatus.GATEWAY_TIMEOUT
                    ? "Upstream service timed out"
                    : "Upstream service is unavailable";
            log.warn("Upstream proxy failure status={} path={} reason={}",
                    status.value(), request.path(), ex.getClass().getSimpleName());
            ProblemDetail problem = ProblemDetails.of(status, type, detail, request.path());
            return ServerResponse.status(status)
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problem);
        }
    }

    private static HttpStatus classifyStatus(Throwable root) {
        // Check connect failures before general HttpTimeoutException because
        // HttpConnectTimeoutException extends HttpTimeoutException.
        for (Throwable t = root; t != null; t = t.getCause()) {
            if (t instanceof HttpConnectTimeoutException
                    || t instanceof ConnectException
                    || t instanceof UnknownHostException) {
                return HttpStatus.SERVICE_UNAVAILABLE;
            }
        }
        for (Throwable t = root; t != null; t = t.getCause()) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return HttpStatus.GATEWAY_TIMEOUT;
            }
        }
        if (root instanceof ResourceAccessException) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        for (Throwable t = root; t != null; t = t.getCause()) {
            if (t instanceof IOException) {
                return HttpStatus.SERVICE_UNAVAILABLE;
            }
        }
        return null;
    }
}
