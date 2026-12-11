package com.orderplatform.orderservice.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class StartupValidationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(FaultPropsConfig.class);

    @Configuration
    @EnableConfigurationProperties(FaultInjectionProperties.class)
    static class FaultPropsConfig {
    }

    @Test
    void failsStartupOnInvalidFaultProperties() {
        contextRunner.withPropertyValues("app.fault.error-rate=-0.1")
                .run(ctx -> assertThat(ctx).hasFailed());

        contextRunner.withPropertyValues("app.fault.error-rate=1.1")
                .run(ctx -> assertThat(ctx).hasFailed());

        contextRunner.withPropertyValues("app.fault.error-rate=abc")
                .run(ctx -> assertThat(ctx).hasFailed());

        contextRunner.withPropertyValues("app.fault.consumer-delay-ms=-1")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void startsCleanlyWithValidFaultProperties() {
        contextRunner.withPropertyValues("app.fault.error-rate=0.25", "app.fault.consumer-delay-ms=100")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    FaultInjectionProperties props = ctx.getBean(FaultInjectionProperties.class);
                    assertThat(props.getErrorRate()).isEqualTo(0.25);
                    assertThat(props.getConsumerDelayMs()).isEqualTo(100L);
                });
    }

    @Test
    void resolvesDatasourceCredentialsFromPostgresEnvVars() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .run(ctx -> {
                    assertThat(ctx.getEnvironment().getProperty("spring.datasource.username"))
                            .isEqualTo("order_svc");
                    assertThat(ctx.getEnvironment().getProperty("spring.datasource.password"))
                            .isEqualTo("order_svc");
                });

        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "POSTGRES_USER=secret_order_user",
                        "POSTGRES_PASSWORD=secret_order_pass"
                )
                .run(ctx -> {
                    assertThat(ctx.getEnvironment().getProperty("spring.datasource.username"))
                            .isEqualTo("secret_order_user");
                    assertThat(ctx.getEnvironment().getProperty("spring.datasource.password"))
                            .isEqualTo("secret_order_pass");
                });
    }
}
