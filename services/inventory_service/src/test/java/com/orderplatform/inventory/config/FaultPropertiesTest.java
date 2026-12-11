package com.orderplatform.inventory.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class FaultPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withUserConfiguration(TestConfig.class);

    @EnableConfigurationProperties(FaultProperties.class)
    static class TestConfig {
    }

    @Test
    void acceptsBoundaryValues() {
        FaultProperties zero = new FaultProperties(0.0, 0L);
        zero.validate();
        assertThat(zero.getErrorRate()).isZero();
        assertThat(zero.getConsumerDelayMs()).isZero();

        FaultProperties one = new FaultProperties(1.0, 2000L);
        one.validate();
        assertThat(one.getErrorRate()).isEqualTo(1.0);
        assertThat(one.getConsumerDelayMs()).isEqualTo(2000L);
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void rejectsInvalidErrorRate(double rate) {
        FaultProperties props = new FaultProperties(rate, 0L);
        assertThatIllegalArgumentException().isThrownBy(props::validate);
    }

    @Test
    void rejectsNegativeConsumerDelay() {
        FaultProperties props = new FaultProperties(0.0, -1L);
        assertThatIllegalArgumentException().isThrownBy(props::validate);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.1", "1.1", "abc"})
    void contextStartupFailsOnInvalidErrorRate(String rawRate) {
        contextRunner
            .withPropertyValues("app.fault.error-rate=" + rawRate, "app.fault.consumer-delay-ms=0")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void contextStartupFailsOnNegativeConsumerDelay() {
        contextRunner
            .withPropertyValues("app.fault.error-rate=0", "app.fault.consumer-delay-ms=-1")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void contextStartupSucceedsOnValidDefaults() {
        contextRunner
            .withPropertyValues("app.fault.error-rate=0", "app.fault.consumer-delay-ms=0")
            .run(ctx -> {
                assertThat(ctx).hasNotFailed();
                FaultProperties bean = ctx.getBean(FaultProperties.class);
                assertThat(bean.getErrorRate()).isZero();
                assertThat(bean.getConsumerDelayMs()).isZero();
            });
    }
}
