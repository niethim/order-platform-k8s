package com.orderplatform.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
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
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "JWT_SECRET=" + TestJwtSupport.TEST_SECRET,
                "FAULT_ERROR_RATE=0"
        })
@AutoConfigureMetrics
class GatewayIntegrationTest {

    private static final String CUSTOMER_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SPOOFED_ID = "99999999-9999-9999-9999-999999999999";

    @RegisterExtension
    static final WireMockExtension orderWireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @RegisterExtension
    static final WireMockExtension inventoryWireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void registerUpstreamUrls(DynamicPropertyRegistry registry) {
        registry.add("ORDER_SERVICE_URL", orderWireMock::baseUrl);
        registry.add("INVENTORY_SERVICE_URL", inventoryWireMock::baseUrl);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    void proxiesOrderCreationStrippingSpoofedHeadersAndInjectingClaims() throws Exception {
        orderWireMock.stubFor(post(urlEqualTo("/api/orders"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"orderId\":\"550e8400-e29b-41d4-a716-446655440000\",\"status\":\"PENDING\"}")));

        String token = TestJwtSupport.validToken(CUSTOMER_ID, "buyer@example.com");
        HttpRequest request = HttpRequest.newBuilder()
                .uri(uri("/api/orders"))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("Idempotency-Key", "idem-123")
                .header("X-Customer-Id", SPOOFED_ID)
                .header("x-customer-email", "attacker@evil.example")
                .POST(HttpRequest.BodyPublishers.ofString("{\"sku\":\"SKU-100\",\"quantity\":2}"))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(HttpStatus.ACCEPTED.value());
        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("status").asText()).isEqualTo("PENDING");

        orderWireMock.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withHeader("X-Customer-Id", equalTo(CUSTOMER_ID))
                .withHeader("X-Customer-Email", equalTo("buyer@example.com"))
                .withHeader("Idempotency-Key", equalTo("idem-123"))
                .withRequestBody(matchingJsonPath("$.sku", equalTo("SKU-100")))
                .withRequestBody(matchingJsonPath("$.quantity", equalTo("2"))));
    }

    @Test
    void proxiesOrderGetByIdAndListWithQueryParams() throws Exception {
        orderWireMock.stubFor(get(urlEqualTo("/api/orders?page=0&size=20"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"items\":[],\"page\":0,\"size\":20,\"totalElements\":0,\"totalPages\":0}")));
        orderWireMock.stubFor(get(urlEqualTo("/api/orders/550e8400-e29b-41d4-a716-446655440000"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"orderId\":\"550e8400-e29b-41d4-a716-446655440000\",\"status\":\"CONFIRMED\"}")));

        String token = TestJwtSupport.validToken(CUSTOMER_ID, null);
        HttpResponse<String> listResp = httpClient.send(
                HttpRequest.newBuilder().uri(uri("/api/orders?page=0&size=20"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(listResp.statusCode()).isEqualTo(HttpStatus.OK.value());

        HttpResponse<String> getResp = httpClient.send(
                HttpRequest.newBuilder().uri(uri("/api/orders/550e8400-e29b-41d4-a716-446655440000"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(getResp.statusCode()).isEqualTo(HttpStatus.OK.value());

        orderWireMock.verify(getRequestedFor(urlEqualTo("/api/orders?page=0&size=20"))
                .withHeader("X-Customer-Id", equalTo(CUSTOMER_ID))
                .withoutHeader("X-Customer-Email"));
        orderWireMock.verify(getRequestedFor(urlEqualTo("/api/orders/550e8400-e29b-41d4-a716-446655440000"))
                .withHeader("X-Customer-Id", equalTo(CUSTOMER_ID)));
    }

    @Test
    void proxiesInventoryPutAndGetWithAntiSpoofing() throws Exception {
        inventoryWireMock.stubFor(put(urlEqualTo("/api/inventory/SKU-100"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sku\":\"SKU-100\",\"availableQty\":50}")));
        inventoryWireMock.stubFor(get(urlEqualTo("/api/inventory/SKU-100"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sku\":\"SKU-100\",\"availableQty\":50}")));

        String token = TestJwtSupport.validToken(CUSTOMER_ID, null);
        HttpResponse<String> putResp = httpClient.send(
                HttpRequest.newBuilder()
                        .uri(uri("/api/inventory/SKU-100"))
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("X-Customer-Id", SPOOFED_ID)
                        .header("X-Customer-Email", "spoof@evil.example")
                        .PUT(HttpRequest.BodyPublishers.ofString("{\"availableQty\":50}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(putResp.statusCode()).isEqualTo(HttpStatus.OK.value());

        HttpResponse<String> getResp = httpClient.send(
                HttpRequest.newBuilder()
                        .uri(uri("/api/inventory/SKU-100"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(getResp.statusCode()).isEqualTo(HttpStatus.OK.value());

        inventoryWireMock.verify(putRequestedFor(urlEqualTo("/api/inventory/SKU-100"))
                .withHeader("X-Customer-Id", equalTo(CUSTOMER_ID))
                .withoutHeader("X-Customer-Email")
                .withRequestBody(matchingJsonPath("$.availableQty", equalTo("50"))));
        inventoryWireMock.verify(getRequestedFor(urlEqualTo("/api/inventory/SKU-100"))
                .withHeader("X-Customer-Id", equalTo(CUSTOMER_ID)));
    }

    @Test
    void returns401ProblemDetailOnMissingOrExpiredJwtWithoutCallingUpstream() throws Exception {
        HttpResponse<String> missingAuth = httpClient.send(
                HttpRequest.newBuilder()
                        .uri(uri("/api/orders"))
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .POST(HttpRequest.BodyPublishers.ofString("{\"sku\":\"SKU-100\",\"quantity\":1}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertProblemDetail(missingAuth, HttpStatus.UNAUTHORIZED, "/api/orders");

        String expiredJwt = TestJwtSupport.tokenWithSecret(
                TestJwtSupport.TEST_SECRET,
                "capstone-auth",
                CUSTOMER_ID,
                null,
                Instant.now().minusSeconds(120),
                Instant.now().minusSeconds(60));
        HttpResponse<String> expiredResponse = httpClient.send(
                HttpRequest.newBuilder()
                        .uri(uri("/api/inventory/SKU-100"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredJwt)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertProblemDetail(expiredResponse, HttpStatus.UNAUTHORIZED, "/api/inventory/SKU-100");

        orderWireMock.verify(0, postRequestedFor(urlEqualTo("/api/orders")));
        inventoryWireMock.verify(0, getRequestedFor(urlEqualTo("/api/inventory/SKU-100")));
    }

    @Test
    void returns404ProblemDetailForUnmatchedRoutes() throws Exception {
        HttpResponse<String> getNotFound = httpClient.send(
                HttpRequest.newBuilder().uri(uri("/unknown/path")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertProblemDetail(getNotFound, HttpStatus.NOT_FOUND, "/unknown/path");

        HttpResponse<String> postNotFound = httpClient.send(
                HttpRequest.newBuilder()
                        .uri(uri("/api/unknown"))
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertProblemDetail(postNotFound, HttpStatus.NOT_FOUND, "/api/unknown");
    }

    @Test
    void exposesActuatorProbesAndPrometheusHistogram() throws Exception {
        HttpResponse<String> liveness = httpClient.send(
                HttpRequest.newBuilder().uri(uri("/actuator/health/liveness")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(liveness.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(objectMapper.readTree(liveness.body()).get("status").asText()).isEqualTo("UP");

        HttpResponse<String> readiness = httpClient.send(
                HttpRequest.newBuilder().uri(uri("/actuator/health/readiness")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(readiness.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(objectMapper.readTree(readiness.body()).get("status").asText()).isEqualTo("UP");

        HttpResponse<String> prometheus = httpClient.send(
                HttpRequest.newBuilder().uri(uri("/actuator/prometheus")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(prometheus.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(prometheus.body()).contains("http_server_requests_seconds_bucket");
    }

    private URI uri(String pathAndQuery) {
        return URI.create("http://localhost:" + port + pathAndQuery);
    }

    private void assertProblemDetail(HttpResponse<String> response, HttpStatus expectedStatus, String expectedInstance)
            throws Exception {
        assertThat(response.statusCode()).isEqualTo(expectedStatus.value());
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .contains(MediaType.APPLICATION_PROBLEM_JSON_VALUE);

        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("type").asText()).isNotBlank();
        assertThat(json.get("title").asText()).isEqualTo(expectedStatus.getReasonPhrase());
        assertThat(json.get("status").asInt()).isEqualTo(expectedStatus.value());
        assertThat(json.get("detail").asText()).isNotBlank();
        assertThat(json.get("instance").asText()).isEqualTo(expectedInstance);
    }
}
