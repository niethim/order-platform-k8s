package com.orderplatform.gateway;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.orderplatform.gateway.support.TestJwtSupport;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

class GatewayStartupTests {

    @Test
    void failsStartupWhenJwtSecretIsMissing() {
        assertThatThrownBy(() -> runContext(
                "JWT_SECRET=",
                "FAULT_ERROR_RATE=0"))
                .isInstanceOf(Exception.class);
    }

    @Test
    void failsStartupWhenJwtSecretIsShorterThan32Bytes() {
        assertThatThrownBy(() -> runContext(
                "JWT_SECRET=short-secret-under-32-bytes",
                "FAULT_ERROR_RATE=0"))
                .isInstanceOf(Exception.class);
    }

    @Test
    void failsStartupWhenFaultErrorRateIsOutOfRangeOrNonNumeric() {
        assertThatThrownBy(() -> runContext(
                "JWT_SECRET=" + TestJwtSupport.TEST_SECRET,
                "FAULT_ERROR_RATE=-0.1"))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> runContext(
                "JWT_SECRET=" + TestJwtSupport.TEST_SECRET,
                "FAULT_ERROR_RATE=1.1"))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> runContext(
                "JWT_SECRET=" + TestJwtSupport.TEST_SECRET,
                "FAULT_ERROR_RATE=not-a-number"))
                .isInstanceOf(Exception.class);
    }

    @Test
    void startsCleanlyWithValidConfiguration() {
        assertThatCode(() -> {
            try (var ctx = runContext(
                    "JWT_SECRET=" + TestJwtSupport.TEST_SECRET,
                    "FAULT_ERROR_RATE=0.25")) {
                // context started successfully
            }
        }).doesNotThrowAnyException();
    }

    private static org.springframework.context.ConfigurableApplicationContext runContext(String... properties) {
        return new SpringApplicationBuilder(EdgeGatewayApplication.class)
                .web(WebApplicationType.NONE)
                .properties(properties)
                .run();
    }
}
