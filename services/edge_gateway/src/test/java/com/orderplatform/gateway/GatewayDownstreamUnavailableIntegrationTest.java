package com.orderplatform.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderplatform.gateway.support.TestJwtSupport;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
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
                "FAULT_ERROR_RATE=0",
                "GATEWAY_CONNECT_TIMEOUT_MS=500"
        })
class GatewayDownstreamUnavailableIntegrationTest {

    private static final String CUSTOMER_ID = "11111111-1111-1111-1111-111111111111";

    @DynamicPropertySource
    static void registerClosedUpstreamPorts(DynamicPropertyRegistry registry) throws IOException {
        int unusedOrderPort = findUnusedPort();
        int unusedInventoryPort = findUnusedPort();
        registry.add("ORDER_SERVICE_URL", () -> "http://127.0.0.1:" + unusedOrderPort);
        registry.add("INVENTORY_SERVICE_URL", () -> "http://127.0.0.1:" + unusedInventoryPort);
    }

    private static int findUnusedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void returns503ProblemDetailWhenUpstreamIsDown() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/orders"))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtSupport.validToken(CUSTOMER_ID, null))
                .POST(HttpRequest.BodyPublishers.ofString("{\"sku\":\"SKU-100\",\"quantity\":1}"))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .contains(MediaType.APPLICATION_PROBLEM_JSON_VALUE);

        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("type").asText()).isEqualTo("urn:problem:service-unavailable");
        assertThat(json.get("title").asText()).isEqualTo("Service Unavailable");
        assertThat(json.get("status").asInt()).isEqualTo(503);
        assertThat(json.get("detail").asText()).isNotBlank();
        assertThat(json.get("instance").asText()).isEqualTo("/api/orders");
    }
}
