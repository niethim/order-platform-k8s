package com.orderplatform.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.orderplatform.gateway.support.TestJwtSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "JWT_SECRET=" + TestJwtSupport.TEST_SECRET,
                "FAULT_ERROR_RATE=1"
        })
class GatewayFaultInjectionIntegrationTest {

    private static final String CUSTOMER_ID = "11111111-1111-1111-1111-111111111111";

    @RegisterExtension
    static final WireMockExtension upstreamWireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void registerUpstreamUrls(DynamicPropertyRegistry registry) {
        registry.add("ORDER_SERVICE_URL", upstreamWireMock::baseUrl);
        registry.add("INVENTORY_SERVICE_URL", upstreamWireMock::baseUrl);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void injects500ProblemDetailOnApiRoutesAndNeverAffectsActuator() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();

        HttpResponse<String> apiResponse = client.send(
                HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + "/api/orders"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtSupport.validToken(CUSTOMER_ID, null))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(apiResponse.statusCode()).isEqualTo(500);
        assertThat(apiResponse.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .contains(MediaType.APPLICATION_PROBLEM_JSON_VALUE);

        JsonNode problem = objectMapper.readTree(apiResponse.body());
        assertThat(problem.get("type").asText()).isEqualTo("urn:problem:fault-injected");
        assertThat(problem.get("title").asText()).isEqualTo("Internal Server Error");
        assertThat(problem.get("status").asInt()).isEqualTo(500);
        assertThat(problem.get("detail").asText()).isNotBlank();
        assertThat(problem.get("instance").asText()).isEqualTo("/api/orders");

        upstreamWireMock.verify(0, getRequestedFor(urlEqualTo("/api/orders")));

        HttpResponse<String> liveness = client.send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/actuator/health/liveness")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(liveness.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(liveness.body()).get("status").asText()).isEqualTo("UP");

        HttpResponse<String> readiness = client.send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/actuator/health/readiness")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(readiness.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(readiness.body()).get("status").asText()).isEqualTo("UP");
    }
}
