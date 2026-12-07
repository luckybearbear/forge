package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.core.CurrentTenantSupplier;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskRepository;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskType;
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 引入引出任务应用服务（spec §5.3 任务中心）：创建（权限双查 + 防重复提交）、取消、查询、
 * 与状态机迁移入口（markRunning/bumpProgress/finish 供 T14 执行器调用；recoverInterrupted 供
 * 启动恢复调用）。
 *
 * <p><b>防重复提交</b>：同租户/同用户/同方向/同模型存在活动任务（PENDING/RUNNING）即拒
 * （EXCH-0409/409，消息携带进行中任务 id）；createdBy 取
 * {@code SecurityContextHolder} 的 {@code Authentication.getName()}，tenantId 取
 * {@link CurrentTenantSupplier}（Web 链由 TokenAuthFilter 填充，二者在请求内必在场）。
 *
 * <p><b>取消语义</b>：{@code requestCancel} 单语句迁移（PENDING/RUNNING→CANCELED）——成功
 * 即静默返回；返回 0 时查实体区分：不存在（或跨租户/软删不可见）→ EXCH-0404/404，已终态 →
 * EXCH-0409/409。RUNNING 中取消由执行器在下一 chunk 前读状态退出（T14）。
 *
 * <p><b>租户/事务语义</b>：仓储迁移查询为 JPQL——判别式对 SELECT/bulk UPDATE 自动追加
 * {@code tenant_id} 与 {@code deleted=false} 谓词（Hibernate 7.4 离线翻译实证），故本类方法
 * 必须在具体租户上下文内调用（Web 请求天然满足；启动恢复由 {@link ExchangeTaskStartupRecovery}
 * 逐任务恢复租户后再委托本类；T14 执行器 worker 自管 setTenantId）。@Modifying 的事务声明
 * 统一在本类方法上，仓储不自带事务。
 */
@Service
public class ExchangeTaskService {

    /** 启动恢复的终态消息（计划钦定字面值）。 */
    static final String INTERRUPTED_MESSAGE = "中断";

    /** 功能级权限码（auth_permission 迁移 V202611191100 三行）。 */
    static final String AUTHORITY_IMPORT = "exchange:import";
    static final String AUTHORITY_EXPORT = "exchange:export";

    private final ExchangeTaskRepository tasks;
    private final ExchangeModelRegistry registry;
    private final ExchangeAuthorityChecker authorityChecker;
    private final CurrentTenantSupplier currentTenantSupplier;

    public ExchangeTaskService(ExchangeTaskRepository tasks, ExchangeModelRegistry registry,
            ExchangeAuthorityChecker authorityChecker, CurrentTenantSupplier currentTenantSupplier) {
        this.tasks = tasks;
        this.registry = registry;
        this.authorityChecker = authorityChecker;
        this.currentTenantSupplier = currentTenantSupplier;
    }

    /**
     * 创建导入任务：registry 解析模型（未注册 EXCH-0400/400）→ 权限双查
     * （{@code exchange:import} + 模型级 authority，任一缺失 403）→ 防重（EXCH-0409/409）→
     * 落 PENDING 行（source_file_id 记上传文件）。执行投递由 T15 控制器调 T14 执行器。
     */
    @Transactional
    public ExchangeTaskEntity createImport(String modelKey, String sourceFileId) {
        ImportModel<?> model = registry.importModel(modelKey);
        authorityChecker.require(AUTHORITY_IMPORT, model.meta().authority());
        return createGuarded(ExchangeTaskType.IMPORT, modelKey, sourceFileId);
    }

    /** 创建导出任务（无源文件；权限 {@code exchange:export} + 模型级 authority）。 */
    @Transactional
    public ExchangeTaskEntity createExport(String modelKey) {
        ExportModel<?> model = registry.exportModel(modelKey);
        authorityChecker.require(AUTHORITY_EXPORT, model.meta().authority());
        return createGuarded(ExchangeTaskType.EXPORT, modelKey, null);
    }

    /**
     * 取消任务：{@code requestCancel}=1 静默成功（PENDING/RUNNING→CANCELED）；=0 时区分
     * 不存在（EXCH-0404/404，跨租户/软删由判别式天然不可见）与已终态（EXCH-0409/409）。
     */
    @Transactional
    public void cancel(String id) {
        if (tasks.requestCancel(id, Instant.now()) == 1) {
            return;
        }
        ExchangeTaskEntity task = tasks.findById(id)
                .orElseThrow(() -> BusinessException.of(ExchangeErrorCodes.EXCH_NOT_FOUND, id)
                        .withHttpStatus(404));
        throw new BusinessException(ExchangeErrorCodes.EXCH_CONFLICT,
                "任务已处于终态 " + task.getStatus() + ": " + id).withHttpStatus(409);
    }

    /** 按 id 取任务：不存在/跨租户/软删 → EXCH-0404/404。 */
    @Transactional(readOnly = true)
    public ExchangeTaskEntity get(String id) {
        return tasks.findById(id)
                .orElseThrow(() -> BusinessException.of(ExchangeErrorCodes.EXCH_NOT_FOUND, id)
                        .withHttpStatus(404));
    }

    /** 任务分页（type/status 可选过滤，null 即不过滤）。 */
    @Transactional(readOnly = true)
    public Page<ExchangeTaskEntity> page(ExchangeTaskType type, ExchangeTaskStatus status,
            Pageable pageable) {
        return tasks.pageBy(type, status, pageable);
    }

    /**
     * 启动恢复单任务（由 {@link ExchangeTaskStartupRecovery} 在该任务租户上下文内调用）：
     * 置 FAILED（"中断"）并冻结最后已知计数。PENDING 行先经 {@code markRunning} 补
     * PENDING→RUNNING 迁移（已 RUNNING 时 0 行无副作用），使 {@code finish} 的
     * {@code WHERE status='RUNNING'} 守卫可通过——状态机方向（PENDING→RUNNING→终态）不旁路。
     */
    @Transactional
    public void recoverInterrupted(ExchangeTaskEntity interrupted) {
        Instant now = Instant.now();
        tasks.markRunning(interrupted.getId(), now);
        tasks.finish(interrupted.getId(), ExchangeTaskStatus.FAILED,
                interrupted.getProcessedRows(), interrupted.getSuccessRows(),
                interrupted.getErrorRows(), INTERRUPTED_MESSAGE, now);
    }

    // ---------------------------------------------------------------- 内部

    private ExchangeTaskEntity createGuarded(ExchangeTaskType type, String modelKey, String sourceFileId) {
        String tenantId = currentTenantSupplier.currentTenantId()
                .orElseThrow(() -> new IllegalStateException("creating exchange task without tenant context"));
        tasks.findActiveBy(tenantId, currentUser(), type, modelKey).ifPresent(active -> {
            throw BusinessException.of(ExchangeErrorCodes.EXCH_CONFLICT, active.getId())
                    .withHttpStatus(409);
        });
        ExchangeTaskEntity task = new ExchangeTaskEntity(type, modelKey);
        task.setSourceFileId(sourceFileId);
        return tasks.save(task);
    }

    private static String currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new IllegalStateException("creating exchange task without authenticated user");
        }
        return authentication.getName();
    }
}
