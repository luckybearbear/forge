package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动恢复（spec §5.3）：应用启动时把全部中断任务（PENDING/RUNNING，跨租户全量）置
 * FAILED（"中断"），避免僵尸任务占据防重窗口——T14 执行器的并发满额兜底（PENDING 留队）
 * 也依赖此恢复在下轮重启时清理。
 *
 * <p><b>租户语义（T11 评审先例 + 本任务离线翻译实证）</b>：本 Runner 无租户上下文——
 * {@link ExchangeTaskRepository#findInterrupted} 为跨租户 native SQL（JPQL 会被 @TenantId
 * 判别式改写为平台租户 "0" 恒空，dependency-rules.md L129 逃生口）；而 {@code finish} 为
 * JPQL（判别式对 bulk UPDATE 追加 {@code tenant_id} 谓词），故对每个任务先
 * {@code setTenantId(任务所属租户)}（判别式在会话开启时解析——恢复必须早于
 * {@code @Transactional} 开启，照 demo 监听器 + REQUIRES_NEW service 的 Phase 2a 定稿模式）
 * → 委托 {@link ExchangeTaskService#recoverInterrupted}（自开事务/会话）→ finally
 * {@code clear()}。逐任务独立事务：单任务恢复失败不影响其余任务（异常上抛中止启动——
 * 恢复失败属部署级异常，诚实失败优于静默跳过）。
 */
@Component
public class ExchangeTaskStartupRecovery implements ApplicationRunner {

    private final ExchangeTaskRepository tasks;
    private final ExchangeTaskService taskService;

    public ExchangeTaskStartupRecovery(ExchangeTaskRepository tasks, ExchangeTaskService taskService) {
        this.tasks = tasks;
        this.taskService = taskService;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (ExchangeTaskEntity interrupted : tasks.findInterrupted()) {
            TenantContextHolder.setTenantId(interrupted.getTenantId());
            try {
                taskService.recoverInterrupted(interrupted);
            } finally {
                TenantContextHolder.clear();
            }
        }
    }
}
