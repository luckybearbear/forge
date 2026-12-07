package io.github.luckybearbear.forge.service.exchange;

import io.github.luckybearbear.forge.service.exchange.app.ExchangeProperties;
import jakarta.persistence.EntityManagerFactory;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * service-exchange 自动配置（照抄 service-organization 范式样板）：应用只须引本 jar（经
 * forge-bom），即得引入引出任务中心全部 bean、JPA 实体/仓库扫描、Flyway 迁移（jar 内
 * {@code db/migration}）与 /app-api 控制器。
 *
 * <p>样板要点（与 OrganizationServiceAutoConfiguration 逐条一致）：
 * <ul>
 * <li><b>@AutoConfiguration 类本身不能被 @ComponentScan 拾取</b>：本类的 @ComponentScan 显式挂
 *     {@link AutoConfigurationExcludeFilter}（自扫排除自身）；消费方 @SpringBootApplication 的组件
 *     扫描自带同一 filter，且本类登记于 AutoConfiguration.imports——双路径均不重复注册。</li>
 * <li>@EntityScan/@EnableJpaRepositories 限定 {@code domain} 子包（Boot 4 注意：@EntityScan 在
 *     新包 {@code org.springframework.boot.persistence.autoconfigure}）。</li>
 * <li>依赖方向铁律：services 依赖 platform+contracts——exchange 消费契约与 platform/storage/job
 *     各 starter，不依赖任何 service。</li>
 * <li>app/ 应用服务（T11 起：ExchangeFileService/RetentionCleaner）经组件扫描装配，依赖
 *     {@code StorageClient} bean（storage-starter 提供）与 JPA 仓库（嵌套配置，消费应用内）；
 *     {@code ExchangeProperties}（forge.exchange.*）经 {@code @EnableConfigurationProperties} 注册。</li>
 * </ul>
 *
 * <p><b>与 Organization 样板的唯一偏差（T10 RED 实证）</b>：@EnableJpaRepositories 不能裸挂本类——
 * 其注册的 {@code jpaSharedEM} 基建 bean 急切实例化时强引用 {@code entityManagerFactory}，在无
 * 数据源/无 JPA 的最小装配上下文（本模块 ApplicationContextRunner 测试，不起 PG）直接启动失败。
 * 照 Boot 自家 {@code DataJpaRepositoriesAutoConfiguration} 的同款守卫收进嵌套配置：
 * {@code @ConditionalOnBean(EntityManagerFactory)} + 本类声明 {@code after = HibernateJpaAutoConfiguration}
 * 保序（消费应用内 EMF bean 定义先注册、守卫先见）；真实应用（demo 等，DataSource+Hibernate 齐备）
 * 行为与 Organization 逐字一致，最小上下文仅装配 Validator 骨架。
 *
 * <p>额外引擎校验器 {@link Validator} bean：导入行级校验（T12 模板校验）经 jakarta validation
 * 引擎执行——应用侧已有校验器（如 Boot validation 自动配置的 LocalValidatorFactoryBean）时经
 * {@code @ConditionalOnMissingBean} 让位。
 */
@AutoConfiguration(after = HibernateJpaAutoConfiguration.class)
@ComponentScan(basePackages = "io.github.luckybearbear.forge.service.exchange",
        excludeFilters = @ComponentScan.Filter(type = FilterType.CUSTOM,
                classes = AutoConfigurationExcludeFilter.class))
@EntityScan(basePackages = "io.github.luckybearbear.forge.service.exchange.domain")
@EnableConfigurationProperties(ExchangeProperties.class)
public class ExchangeServiceAutoConfiguration {

    /** 引擎校验器（hibernate-validator 在本模块编译期依赖内）；消费应用自带 Validator 时整体让位。 */
    @Bean
    @ConditionalOnMissingBean(Validator.class)
    Validator jakartaValidator() {
        return Validation.buildDefaultValidatorFactory().getValidator();
    }

    /**
     * JPA 仓库启用（守卫原因见类 javadoc）：仅当装配上下文已有 {@link EntityManagerFactory} bean
     * 时注册 domain 子包仓库——最小装配（无 JPA）跳过，应用装配（有 JPA）与 Organization 等价。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBean(EntityManagerFactory.class)
    @EnableJpaRepositories(basePackages = "io.github.luckybearbear.forge.service.exchange.domain")
    static class ExchangeJpaRepositoriesConfiguration {
    }
}
