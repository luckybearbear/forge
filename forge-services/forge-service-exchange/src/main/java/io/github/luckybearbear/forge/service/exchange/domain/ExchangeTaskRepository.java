package io.github.luckybearbear.forge.service.exchange.domain;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 引入引出任务仓库（租户表：@TenantId 判别式过滤总生效；软删行由 Hibernate 类级 @SoftDelete
 * 自动排除）。状态迁移 @Modifying 查询（markRunning/bump/finish/cancel）由 Task 13 定签名后补齐。
 */
public interface ExchangeTaskRepository extends JpaRepository<ExchangeTaskEntity, String> {
}
