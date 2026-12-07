package io.github.luckybearbear.forge.service.exchange.domain;

import org.springframework.data.jpa.repository.JpaRepository;

/** 引入引出文件仓库（租户表：@TenantId 判别式过滤总生效；软删行由 Hibernate 类级 @SoftDelete 自动排除）。 */
public interface ExchangeFileRepository extends JpaRepository<ExchangeFileEntity, String> {
}
