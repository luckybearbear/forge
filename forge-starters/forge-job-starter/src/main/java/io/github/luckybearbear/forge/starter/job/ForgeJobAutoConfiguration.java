package io.github.luckybearbear.forge.starter.job;

import com.xxl.job.core.executor.XxlJobExecutor;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 调度底座装配（形态参照 yudao-spring-boot-starter-job，开关默认反转）：
 *
 * <ul>
 *   <li>{@link SchedulingConfiguration}：{@code @EnableScheduling} 恒生效——Spring 原生
 *       {@code @Scheduled} 任务的基线（如 service-exchange 保留期清理任务），不随 xxl-job 开关；</li>
 *   <li>{@link XxlJobExecutorConfiguration}：xxl-job 执行器 opt-in——仅当类路径有
 *       {@code XxlJobSpringExecutor}（xxl-job-core 为 optional 依赖）且
 *       {@code forge.job.enabled=true}（无 matchIfMissing，默认关）时装配。</li>
 * </ul>
 *
 * xxl 类型引用全部收在 {@link XxlJobExecutorConfiguration}（独立 class 文件）内，
 * 外层类不沾——类路径缺 xxl-job-core 时本自动配置仍可安全加载，调度基线不受影响。
 */
@AutoConfiguration
@EnableConfigurationProperties(JobProperties.class)
public class ForgeJobAutoConfiguration {

    /** @EnableScheduling 基线：恒生效（不受 forge.job.enabled 与类路径影响）。 */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class SchedulingConfiguration {
    }

    /** xxl-job 执行器装配：类路径有 XxlJobSpringExecutor 且 forge.job.enabled=true（默认 false）。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(XxlJobSpringExecutor.class)
    @ConditionalOnProperty(prefix = "forge.job", name = "enabled", havingValue = "true")
    static class XxlJobExecutorConfiguration {

        @Bean
        @ConditionalOnMissingBean(XxlJobExecutor.class)
        public XxlJobExecutor xxlJobExecutor(JobProperties properties) {
            JobProperties.Executor executor = properties.getExecutor();
            XxlJobExecutor xxlJobExecutor = new XxlJobSpringExecutor();
            xxlJobExecutor.setAdminAddresses(properties.getAdminAddresses());
            xxlJobExecutor.setAccessToken(properties.getAccessToken());
            xxlJobExecutor.setAppname(executor.getAppName());
            xxlJobExecutor.setIp(executor.getIp());
            xxlJobExecutor.setPort(executor.getPort());
            xxlJobExecutor.setLogPath(executor.getLogPath());
            xxlJobExecutor.setLogRetentionDays(executor.getLogRetentionDays());
            return xxlJobExecutor;
        }
    }
}
