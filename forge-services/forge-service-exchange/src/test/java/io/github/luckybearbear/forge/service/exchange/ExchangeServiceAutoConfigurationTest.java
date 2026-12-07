package io.github.luckybearbear.forge.service.exchange;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class ExchangeServiceAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(ExchangeServiceAutoConfiguration.class));

    @Test
    void providesJakartaValidatorBean() {
        runner.run(ctx -> assertThat(ctx).hasSingleBean(jakarta.validation.Validator.class));
    }
}
