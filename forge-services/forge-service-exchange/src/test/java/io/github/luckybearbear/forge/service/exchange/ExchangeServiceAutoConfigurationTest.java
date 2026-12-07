package io.github.luckybearbear.forge.service.exchange;

import io.github.luckybearbear.forge.platform.core.CurrentTenantSupplier;
import io.github.luckybearbear.forge.platform.storage.StorageClient;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeChunkService;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeExportRunner;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeFileService;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeImportRunner;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeProperties;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeTaskService;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeTaskStartupRecovery;
import io.github.luckybearbear.forge.service.exchange.app.RetentionCleaner;
import io.github.luckybearbear.forge.service.exchange.app.TaskExecutor;
import io.github.luckybearbear.forge.service.exchange.app.VirtualThreadTaskExecutor;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileRepository;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 最小装配测试（T11 起 app 层入扫）：组件扫描拾取的服务依赖 StorageClient、文件/任务仓库与
 * CurrentTenantSupplier——最小上下文（无 JPA/无 storage）以 mock 供给，消费应用由
 * storage-starter、嵌套 JPA 仓库配置与 data-starter 提供真实 bean。
 */
class ExchangeServiceAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(ExchangeServiceAutoConfiguration.class))
            .withBean(StorageClient.class, () -> mock(StorageClient.class))
            .withBean(ExchangeFileRepository.class, () -> mock(ExchangeFileRepository.class))
            .withBean(ExchangeTaskRepository.class, () -> mock(ExchangeTaskRepository.class))
            .withBean(TransactionTemplate.class,
                    () -> new TransactionTemplate(mock(PlatformTransactionManager.class)))
            .withBean(CurrentTenantSupplier.class, () -> new CurrentTenantSupplier() {
                @Override public Optional<String> currentTenantId() { return Optional.empty(); }
                @Override public boolean ignore() { return false; }
            });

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

    /** T13 起：任务服务/启动恢复入扫（恢复 Runner 仅实例化，上下文 runner 不触发 ApplicationRunner）。 */
    @Test
    void providesTaskServiceAndRecoveryBeans() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(ExchangeTaskService.class);
            assertThat(ctx).hasSingleBean(ExchangeTaskStartupRecovery.class);
        });
    }

    /**
     * T14 起：执行器/导入导出 Runner/批事务服务入扫——最小上下文以 mock {@link TransactionTemplate}
     * 供给（真实装配由 Boot 事务自动配置在唯一 PlatformTransactionManager 时提供）；
     * 上下文关闭触发 @PreDestroy 关闭虚拟线程执行器（无在跑任务即立即返回）。
     */
    @Test
    void providesExecutorAndRunnerBeans() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(ExchangeChunkService.class);
            assertThat(ctx).hasSingleBean(ExchangeImportRunner.class);
            assertThat(ctx).hasSingleBean(ExchangeExportRunner.class);
            assertThat(ctx).hasSingleBean(VirtualThreadTaskExecutor.class);
            assertThat(ctx.getBean(TaskExecutor.class)).isSameAs(ctx.getBean(VirtualThreadTaskExecutor.class));
        });
    }
}
