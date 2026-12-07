package io.github.luckybearbear.forge.service.exchange.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 引入引出任务仓库（租户表：@TenantId 判别式过滤总生效；软删行由 Hibernate 类级 @SoftDelete
 * 自动排除）。
 *
 * <p><b>JPQL 与租户/软删语义（Hibernate 7.4.13 离线翻译实证）</b>：JPQL 的 SELECT 与 bulk
 * UPDATE 均被自动追加 {@code tenant_id = <会话开启时解析的租户>} 与 {@code deleted = false}
 * 谓词——markRunning/bumpProgress/finish/requestCancel/findActiveBy/pageBy 依赖该机制获得
 * 行级租户守护（调用上下文：T14 执行器已 setTenantId；Web 请求经 TokenAuthFilter 填充）；
 * 枚举属性与 String 命名参数不兼容（QueryArgumentException），故 status/type 形参一律用枚举、
 * WHERE 守卫用枚举名字面量（字面量渲染已实证）。
 *
 * <p><b>跨租户维护通道</b>：{@link #findInterrupted} 供启动恢复 Runner（ApplicationRunner，
 * 无租户上下文）全量扫描——JPQL 会被判别式改写为平台租户 "0" 恒空（T11 评审实证机制），按
 * 仓库治理规则（docs/architecture/dependency-rules.md：跨租户查询须显式 native SQL 并过评审）
 * 采用显式 native SQL；native 不经 @SoftDelete 改写，{@code deleted = FALSE} 谓词手写。
 * 状态迁移 @Modifying 的事务声明在服务方法上（{@code ExchangeTaskService}），仓储不自带事务。
 */
public interface ExchangeTaskRepository extends JpaRepository<ExchangeTaskEntity, String> {

    /** PENDING→RUNNING 起步迁移（写入 started_at）；0 行 = 已被取消/终态，调用方据此退出。 */
    @Modifying
    @Query("""
            update ExchangeTaskEntity t
               set t.status = 'RUNNING', t.startedAt = :now
             where t.id = :id and t.status = 'PENDING'
            """)
    int markRunning(@Param("id") String id, @Param("now") Instant now);

    /**
     * 分块进度直更计数（processed/success/error 增量累加）：无状态守卫、不经实体加载、不触碰
     * version 列——绕乐观锁的设计点（高频 bump 不产生版本冲突/全列 UPDATE）。
     */
    @Modifying
    @Query("""
            update ExchangeTaskEntity t
               set t.processedRows = t.processedRows + :processed,
                   t.successRows = t.successRows + :success,
                   t.errorRows = t.errorRows + :error
             where t.id = :id
            """)
    int bumpProgress(@Param("id") String id, @Param("processed") long processed,
            @Param("success") long success, @Param("error") long error);

    /**
     * 终态单次迁移（RUNNING→SUCCESS/PARTIAL_SUCCESS/FAILED；写入最终计数、error_message、
     * finished_at）；{@code WHERE status='RUNNING'} 守卫使重复 finish 幂等（返回 0）。
     * 启动恢复路径（PENDING 行）先经 {@link #markRunning} 补迁移，见
     * {@code ExchangeTaskService#recoverInterrupted}。
     */
    @Modifying
    @Query("""
            update ExchangeTaskEntity t
               set t.status = :status,
                   t.processedRows = :processed,
                   t.successRows = :success,
                   t.errorRows = :error,
                   t.errorMessage = :errorMessage,
                   t.finishedAt = :now
             where t.id = :id and t.status = 'RUNNING'
            """)
    int finish(@Param("id") String id, @Param("status") ExchangeTaskStatus status,
            @Param("processed") long processed, @Param("success") long success,
            @Param("error") long error, @Param("errorMessage") String errorMessage,
            @Param("now") Instant now);

    /**
     * 错误报告文件 id 关联回任务行（定向更新，不加载实体、不触碰其余列）：WHERE 守卫
     * {@code status='RUNNING'}——T14 识别的取消竞态修法（requestCancel bulk 不增 version，
     * attach 全实体 save 可在取消后以旧快照回写把 CANCELED 行复活为 RUNNING→SUCCESS）。
     * 守卫返回 0（已取消/终态）即放弃关联，已 store 的报告留待保留期清理兜底（孤儿文件）。
     */
    @Modifying
    @Query("""
            update ExchangeTaskEntity t
               set t.errorReportFileId = :fileId
             where t.id = :id and t.status = 'RUNNING'
            """)
    int attachErrorReport(@Param("id") String id, @Param("fileId") String fileId);

    /**
     * 导出产物文件 id 关联回任务行：守卫与放弃语义同 {@link #attachErrorReport}
     * （状态守卫的定向更新，取消竞态窗口内不复活终态）。
     */
    @Modifying
    @Query("""
            update ExchangeTaskEntity t
               set t.resultFileId = :fileId
             where t.id = :id and t.status = 'RUNNING'
            """)
    int attachResult(@Param("id") String id, @Param("fileId") String fileId);

    /**
     * 取消迁移（PENDING/RUNNING→CANCELED，写入 finished_at）：RUNNING 中取消由执行器在下一
     * chunk 前读状态退出（T14）；返回 0 = 不存在/已终态，由服务层区分 404/409。
     */
    @Modifying
    @Query("""
            update ExchangeTaskEntity t
               set t.status = 'CANCELED', t.finishedAt = :now
             where t.id = :id and t.status in ('PENDING', 'RUNNING')
            """)
    int requestCancel(@Param("id") String id, @Param("now") Instant now);

    /**
     * 启动恢复扫描（跨租户维护通道，见类 javadoc）：取全部未删的 PENDING/RUNNING 行。
     * native 不经判别式/软删改写，谓词手写。
     */
    @Query(value = "select * from exchange_task where deleted = FALSE "
            + "and status in ('PENDING', 'RUNNING')", nativeQuery = true)
    List<ExchangeTaskEntity> findInterrupted();

    /**
     * 防重复提交查询：同租户/同用户/同方向/同模型的活动任务（PENDING/RUNNING）唯一——
     * 命中即 EXCH-0409。显式 {@code tenantId} 谓词与判别式改写叠加（双保险，二者语义一致）。
     */
    @Query("""
            select t from ExchangeTaskEntity t
             where t.tenantId = :tenantId
               and t.createdBy = :createdBy
               and t.type = :type
               and t.modelKey = :modelKey
               and t.status in ('PENDING', 'RUNNING')
            """)
    Optional<ExchangeTaskEntity> findActiveBy(@Param("tenantId") String tenantId,
            @Param("createdBy") String createdBy, @Param("type") ExchangeTaskType type,
            @Param("modelKey") String modelKey);

    /** 任务分页（type/status 为可选过滤，null 即不过滤）。 */
    @Query("""
            select t from ExchangeTaskEntity t
             where (:type is null or t.type = :type)
               and (:status is null or t.status = :status)
            """)
    Page<ExchangeTaskEntity> pageBy(@Param("type") ExchangeTaskType type,
            @Param("status") ExchangeTaskStatus status, Pageable pageable);
}
