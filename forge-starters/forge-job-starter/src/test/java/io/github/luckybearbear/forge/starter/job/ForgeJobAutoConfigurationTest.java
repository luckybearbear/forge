package io.github.luckybearbear.forge.starter.job;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class ForgeJobAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(ForgeJobAutoConfiguration.class));

    @Test
    void disabledByDefault_noXxlExecutorButSchedulingOn() {
        runner.run(ctx -> {
            assertThat(ctx).doesNotHaveBean(com.xxl.job.core.executor.XxlJobExecutor.class);
            // Spring 7 起该 BPP 注册名为 org.springframework.scheduling.config.internalScheduledAnnotationProcessor
            // （不再等于类全名），按类型断言以免耦合版本相关的基建 bean 命名
            assertThat(ctx).hasSingleBean(org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor.class);
        });
    }

    @Test
    void enabledAssemblesExecutor() {
        runner.withPropertyValues(
                "forge.job.enabled=true",
                "forge.job.admin-addresses=http://localhost:9090/xxl-job-admin",
                "forge.job.executor.app-name=forge-demo",
                "forge.job.executor.log-path=./logs/xxl-job")
            .run(ctx -> assertThat(ctx).hasSingleBean(com.xxl.job.core.executor.XxlJobExecutor.class));
    }
}
