package com.orderplatform.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "JWT_SECRET=" + TestJwtSupport.TEST_SECRET,
                "FAULT_ERROR_RATE=0",
                "GATEWAY_CONNECT_TIMEOUT_MS=500",
                "GATEWAY_RESPONSE_TIMEOUT_MS=300"
        })
class GatewayTimeoutIntegrationTest {

    private static final String CUSTOMER_ID = "11111111-1111-1111-1111-111111111111";

    @RegisterExtension
    static final WireMockExtension orderWireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void registerUpstreamUrls(DynamicPropertyRegistry registry) {
        registry.add("ORDER_SERVICE_URL", orderWireMock::baseUrl);
        registry.add("INVENTORY_SERVICE_URL", orderWireMock::baseUrl);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void returns504ProblemDetailWhenUpstreamExceedsResponseTimeout() throws Exception {
        orderWireMock.stubFor(get(urlEqualTo("/api/orders/550e8400-e29b-41d4-a716-446655440000"))
                .willReturn(aResponse()
                        .withFixedDelay(1500)
                        .withStatus(200)
                        .withBody("{}")));

        // Dedicated HTTP client with 5s timeout so the test client outlives the 300ms gateway timeout.
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/orders/550e8400-e29b-41d4-a716-446655440000"))
                .timeout(Duration.ofSeconds(5))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtSupport.validToken(CUSTOMER_ID, null))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(504);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .contains("application/problem+json");

        JsonNode json = objectMapper.readTree(response.body());
        assertThat(json.get("type").asText()).isEqualTo("urn:problem:gateway-timeout");
        assertThat(json.get("title").asText()).isEqualTo("Gateway Timeout");
        assertThat(json.get("status").asInt()).isEqualTo(504);
        assertThat(json.get("detail").asText()).isNotBlank();
        assertThat(json.get("instance").asText()).isEqualTo("/api/orders/550e8400-e29b-41d4-a716-446655440000");
    }
}
