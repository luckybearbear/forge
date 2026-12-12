package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskType;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * 虚拟线程执行器：按 type 分发 + 提交时点的租户在 worker 上重放（TTL 裸线程不继承）+
 * 满额 tryAcquire 非阻塞拒绝（任务留 PENDING、不调 runner、submit 即返）+ worker 结束释放许可。
 */
class VirtualThreadTaskExecutorTest {

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void dispatchesByTypeAndReplaysTenantOnWorker() throws Exception {
        ExchangeImportRunner importRunner = mock(ExchangeImportRunner.class);
        ExchangeExportRunner exportRunner = mock(ExchangeExportRunner.class);
        VirtualThreadTaskExecutor executor =
                new VirtualThreadTaskExecutor(importRunner, exportRunner, new ExchangeProperties());

        AtomicReference<String> importTenant = new AtomicReference<>();
        CountDownLatch importDone = new CountDownLatch(1);
        doAnswer(invocation -> {
            importTenant.set(TenantContextHolder.getTenantId().orElse(null));
            importDone.countDown();
            return null;
        }).when(importRunner).run("t-i");
        AtomicReference<String> exportTenant = new AtomicReference<>();
        CountDownLatch exportDone = new CountDownLatch(1);
        doAnswer(invocation -> {
            exportTenant.set(TenantContextHolder.getTenantId().orElse(null));
            exportDone.countDown();
            return null;
        }).when(exportRunner).run("t-e");

        executor.submit(task(ExchangeTaskType.IMPORT, "t-i", "tenant-i"));
        executor.submit(task(ExchangeTaskType.EXPORT, "t-e", "tenant-e"));

        assertThat(importDone.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(exportDone.await(5, TimeUnit.SECONDS)).isTrue();
        // worker 线程上租户已从提交实体重放（各自任务租户；TTL 裸线程不继承请求上下文）
        assertThat(importTenant.get()).isEqualTo("tenant-i");
        assertThat(exportTenant.get()).isEqualTo("tenant-e");
        verify(importRunner).run("t-i");
        verify(exportRunner).run("t-e");
    }

    @Test
    void saturatedExecutorRejectsNonBlockingAndReleasesAfterCompletion() throws Exception {
        ExchangeImportRunner importRunner = mock(ExchangeImportRunner.class);
        ExchangeProperties properties = new ExchangeProperties();
        properties.setMaxConcurrentTasks(1);
        VirtualThreadTaskExecutor executor =
                new VirtualThreadTaskExecutor(importRunner, mock(ExchangeExportRunner.class), properties);

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            started.countDown();
            release.await();
            return null;
        }).when(importRunner).run("t-1");

        executor.submit(task(ExchangeTaskType.IMPORT, "t-1", "tenant-1"));
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue(); // 首任务占满唯一许可

        long begin = System.nanoTime();
        executor.submit(task(ExchangeTaskType.IMPORT, "t-2", "tenant-2")); // 满额：同步拒绝不阻塞
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        assertThat(elapsedMs).isLessThan(2000);
        verify(importRunner, never()).run("t-2"); // 拒绝是同步的：submit 返回即定局，任务留 PENDING

        release.countDown();
        // 许可释放与 submit 之间存在窗口（worker finally 释放），按真实语义"下轮提交兜底"
        // 轮询重提交直至 t-3 被分发（满额提交被拒无副作用）
        CountDownLatch t3Started = new CountDownLatch(1);
        doAnswer(invocation -> {
            t3Started.countDown();
            return null;
        }).when(importRunner).run("t-3");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!t3Started.await(10, TimeUnit.MILLISECONDS)) {
            assertThat(System.nanoTime() < deadline).isTrue();
            executor.submit(task(ExchangeTaskType.IMPORT, "t-3", "tenant-3"));
        }
    }

    @Test
    void runnerFailureDoesNotLeakPermit() throws Exception {
        ExchangeImportRunner importRunner = mock(ExchangeImportRunner.class);
        ExchangeProperties properties = new ExchangeProperties();
        properties.setMaxConcurrentTasks(1);
        VirtualThreadTaskExecutor executor =
                new VirtualThreadTaskExecutor(importRunner, mock(ExchangeExportRunner.class), properties);

        doThrow(new RuntimeException("boom")).when(importRunner).run("t-x");
        executor.submit(task(ExchangeTaskType.IMPORT, "t-x", "tenant-x"));
        verify(importRunner, timeout(5000)).run("t-x");

        // verify(timeout) 在 mock 调用被记录即返回，早于 worker finally 的 permits.release()——
        // 同步点须是「许可归还」而非「调用记录」：满额提交被拒无副作用（生产语义：PENDING 由
        // 下轮提交兜底），故轮询重提交直至 t-y 被分发；若许可真被泄漏则 t-y 永不执行、超时红
        CountDownLatch tyDispatched = new CountDownLatch(1);
        doAnswer(invocation -> {
            tyDispatched.countDown();
            throw new RuntimeException("boom");
        }).when(importRunner).run("t-y");
        Awaitility.await("t-y 在异常许可归还后被分发（泄漏则超时红）")
                .atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(10))
                .until(() -> {
                    executor.submit(task(ExchangeTaskType.IMPORT, "t-y", "tenant-y"));
                    return tyDispatched.getCount() == 0;
                });
    }

    static ExchangeTaskEntity task(ExchangeTaskType type, String id, String tenantId) {
        ExchangeTaskEntity task = new ExchangeTaskEntity(type, "m");
        task.setId(id);
        task.setTenantId(tenantId);
        return task;
    }
}
