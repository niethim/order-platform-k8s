package com.orderplatform.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class FaultInjectionFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void injects500WhenRandomSampleBelowRateAndPassesThroughOtherwise() throws Exception {
        FaultInjectionFilter injectFilter = new FaultInjectionFilter(0.5, objectMapper, () -> 0.1);
        MockHttpServletRequest apiReq = new MockHttpServletRequest("GET", "/api/orders");
        MockHttpServletResponse injectResp = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        injectFilter.doFilter(apiReq, injectResp, (req, res) -> called.set(true));

        assertThat(called).isFalse();
        assertThat(injectResp.getStatus()).isEqualTo(500);
        assertThat(injectResp.getContentType()).isEqualTo("application/problem+json");
        JsonNode json = objectMapper.readTree(injectResp.getContentAsString());
        assertThat(json.get("type").asText()).isEqualTo("urn:problem:fault-injected");
        assertThat(json.get("status").asInt()).isEqualTo(500);
        assertThat(json.get("instance").asText()).isEqualTo("/api/orders");

        FaultInjectionFilter passFilter = new FaultInjectionFilter(0.5, objectMapper, () -> 0.9);
        MockHttpServletResponse passResp = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        passFilter.doFilter(apiReq, passResp, chain);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void skipsActuatorEndpointsEvenAtFullFaultRate() throws Exception {
        FaultInjectionFilter filter = new FaultInjectionFilter(1.0, objectMapper, () -> 0.0);
        MockHttpServletRequest actuatorReq = new MockHttpServletRequest("GET", "/actuator/prometheus");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(actuatorReq, resp, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(resp.getStatus()).isEqualTo(200);
    }
}
