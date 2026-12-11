package com.orderplatform.orderservice.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FaultInjectionPropertiesTest {

    @Test
    void acceptsValidBoundaryValues() {
        FaultInjectionProperties zero = new FaultInjectionProperties();
        zero.setErrorRate(0.0);
        zero.setConsumerDelayMs(0L);
        assertThatCode(zero::validate).doesNotThrowAnyException();

        FaultInjectionProperties max = new FaultInjectionProperties();
        max.setErrorRate(1.0);
        max.setConsumerDelayMs(2000L);
        assertThatCode(max::validate).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.01, 1.01, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void rejectsInvalidErrorRate(double errorRate) {
        FaultInjectionProperties props = new FaultInjectionProperties();
        props.setErrorRate(errorRate);
        assertThatThrownBy(props::validate).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNegativeConsumerDelay() {
        FaultInjectionProperties props = new FaultInjectionProperties();
        props.setConsumerDelayMs(-1L);
        assertThatThrownBy(props::validate).isInstanceOf(IllegalArgumentException.class);
    }
}
