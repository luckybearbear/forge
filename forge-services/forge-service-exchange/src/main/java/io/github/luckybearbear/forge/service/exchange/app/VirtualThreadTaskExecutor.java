package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 虚拟线程执行器（spec §6.4）：{@code newVirtualThreadPerTaskExecutor()} + 全局
 * {@link Semaphore}（forge.exchange.max-concurrent-tasks，默认 4）限并发；队列即 PENDING 行
 * （无内存队列——满额任务留库，由下轮提交/启动恢复兜底）。
 *
 * <p><b>满额非阻塞拒绝</b>：submit 用 {@link Semaphore#tryAcquire()}——满则记日志返回，
 * 不阻塞 Web 线程；worker 结束（含异常）在 finally 释放许可。
 *
 * <p><b>租户重放（worker 模式，铁律同事件消费）</b>：TTL 裸线程不继承请求上下文
 * （{@code TenantContextHolder} 的 childValue 显式置 null），worker 以<b>提交时点任务行自带的
 * tenantId</b> 重放租户再进入 Runner（Runner 内部 findById/判别式改写依赖该上下文；Runner
 * 亦会按加载到的任务行再设一次并 finally clear，幂等不冲突）。
 */
@Component
public class VirtualThreadTaskExecutor implements TaskExecutor {

    private static final Logger log = LoggerFactory.getLogger(VirtualThreadTaskExecutor.class);

    private final ExchangeImportRunner importRunner;
    private final ExchangeExportRunner exportRunner;
    private final ExecutorService executor;
    private final Semaphore permits;

    public VirtualThreadTaskExecutor(ExchangeImportRunner importRunner,
            ExchangeExportRunner exportRunner, ExchangeProperties properties) {
        this.importRunner = importRunner;
        this.exportRunner = exportRunner;
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.permits = new Semaphore(properties.getMaxConcurrentTasks());
    }

    @Override
    public void submit(ExchangeTaskEntity task) {
        if (!permits.tryAcquire()) {
            log.warn("并发任务已满（{}），任务保持 PENDING 待下轮提交/启动恢复兜底: {}",
                    permits.availablePermits(), task.getId());
            return;
        }
        executor.execute(() -> {
            TenantContextHolder.setTenantId(task.getTenantId());
            try {
                switch (task.getType()) {
                    case IMPORT -> importRunner.run(task.getId());
                    case EXPORT -> exportRunner.run(task.getId());
                }
            } catch (RuntimeException e) {
                // Runner 内部已自兜底（finish FAILED），此处兜 Worker 入口异常（如任务行不可见）
                log.error("引入引出任务 worker 异常: {}", task.getId(), e);
            } finally {
                TenantContextHolder.clear();
                permits.release();
            }
        });
    }

    /** 应用关停：等待在跑任务收尾（虚拟线程任务量小，短暂等待可接受）。 */
    @PreDestroy
    void shutdown() {
        executor.close(); // JDK 25：ExecutorService#close 不再声明受检异常
    }
}
