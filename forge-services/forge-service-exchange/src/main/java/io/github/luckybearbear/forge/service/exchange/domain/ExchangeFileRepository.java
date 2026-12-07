package io.github.luckybearbear.forge.service.exchange.domain;

import io.github.luckybearbear.forge.platform.data.AbstractAuditableEntity;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 引入引出文件仓库（租户表：@TenantId 判别式过滤总生效；软删行由 Hibernate 类级 @SoftDelete
 * 自动排除）。保留期清理两条新增方法为<b>跨租户维护通道</b>：后台清理任务（RetentionCleaner）
 * 无租户上下文运行，JPQL/HQL 会被 @TenantId 判别式改写为恒空（平台视角 tenant_id='0'），故按
 * 仓库治理规则（docs/architecture/dependency-rules.md：跨租户查询须显式 native SQL 并过评审）
 * 采用显式 native SQL；native 不经 Hibernate @SoftDelete 自动改写，deleted 过滤须手写。
 */
public interface ExchangeFileRepository extends JpaRepository<ExchangeFileEntity, String> {

    /** 保留期清理单批上限（查询 limit 与服务层循环终止条件共用）。 */
    int EXPIRED_BATCH_LIMIT = 500;

    /**
     * 取一批创建时间早于 cutoff 的未删文件（跨租户、按 created_at 升序、限
     * {@value EXPIRED_BATCH_LIMIT} 行）：调用方（清理服务）循环取批至取尽——软删后
     * deleted=FALSE 谓词使已清行不再入选，循环必然推进。
     */
    @Query(value = "select * from exchange_file where deleted = FALSE and created_at < :cutoff "
            + "order by created_at limit " + EXPIRED_BATCH_LIMIT, nativeQuery = true)
    List<ExchangeFileEntity> findExpiredBefore(@Param("cutoff") Instant cutoff);

    /**
     * 批量软删元数据行（跨租户维护通道，见类 javadoc）：deleted 置 TRUE、updated_at 刷新，
     * deleted=FALSE 守卫使重复清理幂等（返回 0）。返回实际软删行数。
     */
    default int softDeleteAll(List<ExchangeFileEntity> expiredFiles) {
        List<String> ids = expiredFiles.stream().map(AbstractAuditableEntity::getId).toList();
        if (ids.isEmpty()) {
            return 0;
        }
        return softDeleteByIdIn(ids);
    }

    /** {@link #softDeleteAll} 的 DB 侧实现（default 方法经仓库代理分派，@Modifying 语义照常生效）。 */
    @Modifying
    @Query(value = "update exchange_file set deleted = TRUE, updated_at = now() "
            + "where deleted = FALSE and id in (:ids)", nativeQuery = true)
    int softDeleteByIdIn(@Param("ids") List<String> ids);
}
