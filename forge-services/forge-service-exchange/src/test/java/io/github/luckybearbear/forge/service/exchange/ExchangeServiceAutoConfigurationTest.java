package io.github.luckybearbear.forge.service.exchange;

import io.github.luckybearbear.forge.platform.storage.StorageClient;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeFileService;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeProperties;
import io.github.luckybearbear.forge.service.exchange.app.RetentionCleaner;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 最小装配测试（T11 起 app 层入扫）：组件扫描拾取的 ExchangeFileService/RetentionCleaner 依赖
 * StorageClient 与 ExchangeFileRepository——最小上下文（无 JPA/无 storage）以 mock 供给，
 * 消费应用由 storage-starter 与嵌套 JPA 仓库配置提供真实 bean。
 */
class ExchangeServiceAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(ExchangeServiceAutoConfiguration.class))
            .withBean(StorageClient.class, () -> mock(StorageClient.class))
            .withBean(ExchangeFileRepository.class, () -> mock(ExchangeFileRepository.class));

    @Test
    void providesJakartaValidatorBean() {
        runner.run(ctx -> assertThat(ctx).hasSingleBean(jakarta.validation.Validator.class));
    }

    @Test
    void providesFileServiceBeans() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(ExchangeProperties.class);
            assertThat(ctx).hasSingleBean(ExchangeFileService.class);
            assertThat(ctx).hasSingleBean(RetentionCleaner.class);
        });
    }

    /** T12 起：注册表/权限校验器入扫——最小上下文无任何 SPI 实现时注入空列表，注册表为空索引。 */
    @Test
    void providesRegistryAndAuthorityCheckerBeans() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(
                    io.github.luckybearbear.forge.service.exchange.app.ExchangeModelRegistry.class);
            assertThat(ctx).hasSingleBean(
                    io.github.luckybearbear.forge.service.exchange.app.ExchangeAuthorityChecker.class);
            assertThat(ctx.getBean(io.github.luckybearbear.forge.service.exchange.app.ExchangeModelRegistry.class)
                    .list()).isEmpty();
        });
    }
}
