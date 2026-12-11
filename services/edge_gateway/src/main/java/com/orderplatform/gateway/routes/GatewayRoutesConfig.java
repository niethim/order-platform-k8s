package com.orderplatform.gateway.routes;

import com.orderplatform.gateway.config.GatewayProperties;
import com.orderplatform.gateway.error.ProblemDetails;
import com.orderplatform.gateway.security.JwtAuthenticationException;
import com.orderplatform.gateway.security.JwtVerifier;
import com.orderplatform.gateway.security.VerifiedPrincipal;
import java.net.URI;
import java.net.http.HttpClient;
import org.springframework.boot.http.client.JdkClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions;
import org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions;
import org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Defines Spring Cloud Gateway WebMVC routes, JWT anti-spoofing filter, and HTTP/1.1 client config.
 */
@Configuration
public class GatewayRoutesConfig {

    static final String HEADER_CUSTOMER_ID = "X-Customer-Id";
    static final String HEADER_CUSTOMER_EMAIL = "X-Customer-Email";

    @Bean
    ClientHttpRequestFactoryBuilderCustomizer<JdkClientHttpRequestFactoryBuilder> http11ClientCustomizer() {
        // Force HTTP/1.1 to avoid h2c upgrade EOFExceptions against Spring Boot upstreams.
        return builder -> builder.withHttpClientCustomizer(
                client -> client.version(HttpClient.Version.HTTP_1_1));
    }

    @Bean
    RouterFunction<ServerResponse> gatewayRoutes(
            GatewayProperties properties,
            JwtVerifier jwtVerifier,
            UpstreamErrorHandler upstreamErrorHandler) {
        HandlerFilterFunction<ServerResponse, ServerResponse> authFilter = jwtAuthFilter(jwtVerifier);
        RouterFunction<ServerResponse> ordersRoute = proxyRoute(
                "orders", "/api/orders", properties.orderServiceUrl(), authFilter, upstreamErrorHandler);
        RouterFunction<ServerResponse> inventoryRoute = proxyRoute(
                "inventory", "/api/inventory", properties.inventoryServiceUrl(), authFilter, upstreamErrorHandler);
        return ordersRoute.and(inventoryRoute);
    }

    private RouterFunction<ServerResponse> proxyRoute(
            String routeId,
            String basePath,
            URI targetUri,
            HandlerFilterFunction<ServerResponse, ServerResponse> authFilter,
            UpstreamErrorHandler upstreamErrorHandler) {
        return GatewayRouterFunctions.route(routeId)
                .route(RequestPredicates.path(basePath).or(RequestPredicates.path(basePath + "/**")),
                        HandlerFunctions.http())
                .filter(authFilter)
                .before(BeforeFilterFunctions.uri(targetUri))
                .filter(upstreamErrorHandler)
                .build();
    }

    private HandlerFilterFunction<ServerResponse, ServerResponse> jwtAuthFilter(JwtVerifier jwtVerifier) {
        return (request, next) -> {
            final VerifiedPrincipal principal;
            try {
                principal = jwtVerifier.verify(request.headers().firstHeader(HttpHeaders.AUTHORIZATION));
            } catch (JwtAuthenticationException ex) {
                ProblemDetail problem = ProblemDetails.of(
                        HttpStatus.UNAUTHORIZED,
                        "urn:problem:unauthorized",
                        ex.getMessage(),
                        request.path());
                return ServerResponse.status(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body(problem);
            }

            ServerRequest sanitizedRequest = ServerRequest.from(request)
                    .headers(headers -> {
                        headers.remove(HEADER_CUSTOMER_ID);
                        headers.remove(HEADER_CUSTOMER_EMAIL);
                        headers.set(HEADER_CUSTOMER_ID, principal.customerId());
                        if (principal.email() != null && !principal.email().isBlank()) {
                            headers.set(HEADER_CUSTOMER_EMAIL, principal.email());
                        }
                    })
                    .build();
            return next.handle(sanitizedRequest);
        };
    }
}
