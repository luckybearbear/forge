package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheet;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskRepository;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskType;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 任务服务 + 启动恢复单测（计划 1021-1058 测试模板为基，两处对实际 API 的适配（T12 勘误同源）：
 * BusinessException 取值方法为 {@code errorCode()}（模板误写 getErrorCode）；枚举 path 的仓储参数
 * 用枚举而非 String（Hibernate 7.4 对 String 参数绑枚举属性抛 QueryArgumentException，
 * 本任务离线翻译实证——模板的 eq("IMPORT") 相应为 eq(ExchangeTaskType.IMPORT)）。
 * 补充：cancel 404 分支/create 正常路径/权限拒绝/未知模型 400/page 委托/recovery 租户恢复语义。
 */
class ExchangeTaskServiceTest {

    private static final String TENANT = "tenant-1";

    @ExchangeSheet(key = "m", name = "M")
    public record MRow(String code) {}

    static class MImport implements ImportModel<MRow> {
        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("m", "M", MRow.class, WriteMode.UPSERT, "code", "m:import");
        }
        @Override public Map<String, MRow> loadExisting(Collection<String> keys) { return Map.of(); }
        @Override public void saveBatch(List<MRow> rows) {}
    }

    ExchangeTaskRepository repo;
    ExchangeTaskService service;
    ExchangeTaskStartupRecovery recovery;

    @BeforeEach
    void setUp() {
        repo = mock(ExchangeTaskRepository.class);
        service = new ExchangeTaskService(repo,
                new ExchangeModelRegistry(List.of(new MImport()), List.of()),
                new ExchangeAuthorityChecker(), fixedTenant(TENANT));
        recovery = new ExchangeTaskStartupRecovery(repo, service);
        when(repo.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                "u", "n", "exchange:import", "m:import"));
    }

    @AfterEach
    void clearContexts() {
        SecurityContextHolder.clearContext();
        TenantContextHolder.clear();
    }

    // ---------------------------------------------------------------- create

    @Test
    void createImportSavesPendingTaskWithRequestContext() {
        ExchangeTaskEntity task = service.createImport("m", "f-1");
        assertThat(task.getType()).isEqualTo(ExchangeTaskType.IMPORT);
        assertThat(task.getStatus()).isEqualTo(ExchangeTaskStatus.PENDING);
        assertThat(task.getModelKey()).isEqualTo("m");
        assertThat(task.getSourceFileId()).isEqualTo("f-1");
        verify(repo).findActiveBy(TENANT, "u", ExchangeTaskType.IMPORT, "m");
    }

    @Test
    void createImportRejectsWhenActiveTaskExists() {
        when(repo.findActiveBy(TENANT, "u", ExchangeTaskType.IMPORT, "m"))
                .thenReturn(Optional.of(task("t-active", TENANT, ExchangeTaskStatus.PENDING, 0, 0, 0)));
        assertThatThrownBy(() -> service.createImport("m", "f-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode().code()).isEqualTo(ExchangeErrorCodes.EXCH_CONFLICT.code());
                    assertThat(e.httpStatus()).isEqualTo(409);
                });
        verify(repo, never()).save(any());
    }

    @Test
    void createImportDeniedWithoutModelAuthority() {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("u", "n", "exchange:import"));
        assertThatThrownBy(() -> service.createImport("m", "f-1"))
                .isInstanceOf(AccessDeniedException.class);
        verify(repo, never()).save(any());
    }

    @Test
    void createImportUnknownModelRejectedWith400() {
        assertThatThrownBy(() -> service.createImport("nope", "f-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode().code()).isEqualTo(ExchangeErrorCodes.EXCH_MODEL_NOT_FOUND.code());
                    assertThat(e.httpStatus()).isEqualTo(400);
                });
    }

    // ---------------------------------------------------------------- cancel

    @Test
    void cancelRunningTaskIsCancelledAndTerminalTaskConflicts() {
        when(repo.requestCancel(eq("t-running"), any())).thenReturn(1);
        when(repo.findById("t-done")).thenReturn(Optional.of(
                task("t-done", TENANT, ExchangeTaskStatus.SUCCESS, 3, 3, 0)));
        service.cancel("t-running"); // 不抛（requestCancel=1 静默）
        assertThatThrownBy(() -> service.cancel("t-done"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode().code()).isEqualTo(ExchangeErrorCodes.EXCH_CONFLICT.code());
                    assertThat(e.httpStatus()).isEqualTo(409);
                });
    }

    @Test
    void cancelMissingTaskRejectedWith404() {
        when(repo.requestCancel(eq("t-x"), any())).thenReturn(0);
        when(repo.findById("t-x")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.cancel("t-x"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode().code()).isEqualTo(ExchangeErrorCodes.EXCH_NOT_FOUND.code());
                    assertThat(e.httpStatus()).isEqualTo(404);
                });
    }

    // ---------------------------------------------------------------- get/page

    @Test
    void getMissingTaskRejectedWith404() {
        when(repo.findById("t-x")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get("t-x"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode().code()).isEqualTo(ExchangeErrorCodes.EXCH_NOT_FOUND.code());
                    assertThat(e.httpStatus()).isEqualTo(404);
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageDelegatesOptionalFilters() {
        Page<ExchangeTaskEntity> expected = mock(Page.class);
        Pageable pageable = PageRequest.of(0, 20);
        when(repo.pageBy(ExchangeTaskType.IMPORT, ExchangeTaskStatus.PENDING, pageable)).thenReturn(expected);
        when(repo.pageBy(null, null, pageable)).thenReturn(expected);
        assertThat(service.page(ExchangeTaskType.IMPORT, ExchangeTaskStatus.PENDING, pageable))
                .isSameAs(expected);
        assertThat(service.page(null, null, pageable)).isSameAs(expected);
    }

    // ---------------------------------------------------------------- recovery

    @Test
    void recoveryFailsAllInterruptedTasksUnderTheirOwnTenant() {
        ExchangeTaskEntity pending = task("r1", "tenant-a", ExchangeTaskStatus.PENDING, 0, 0, 0);
        ExchangeTaskEntity running = task("r2", "tenant-b", ExchangeTaskStatus.RUNNING, 10, 7, 3);
        when(repo.findInterrupted()).thenReturn(List.of(pending, running));
        Map<String, String> tenantAtFinish = new HashMap<>();
        when(repo.finish(eq("r1"), eq(ExchangeTaskStatus.FAILED), eq(0L), eq(0L), eq(0L),
                eq(ExchangeTaskService.INTERRUPTED_MESSAGE), any(Instant.class))).thenAnswer(invocation -> {
            tenantAtFinish.put("r1", TenantContextHolder.getTenantId().orElse(null));
            return 1;
        });
        when(repo.finish(eq("r2"), eq(ExchangeTaskStatus.FAILED), eq(10L), eq(7L), eq(3L),
                eq(ExchangeTaskService.INTERRUPTED_MESSAGE), any(Instant.class))).thenAnswer(invocation -> {
            tenantAtFinish.put("r2", TenantContextHolder.getTenantId().orElse(null));
            return 1;
        });

        recovery.run(null);

        // PENDING 行先经 markRunning 补迁移使 finish 的 RUNNING 守卫可通过；RUNNING 行 markRunning 恒 0 行
        verify(repo).markRunning(eq("r1"), any(Instant.class));
        verify(repo).markRunning(eq("r2"), any(Instant.class));
        // 终态迁移携带最后已知计数与"中断"消息
        verify(repo).finish(eq("r1"), eq(ExchangeTaskStatus.FAILED), eq(0L), eq(0L), eq(0L),
                eq(ExchangeTaskService.INTERRUPTED_MESSAGE), any(Instant.class));
        verify(repo).finish(eq("r2"), eq(ExchangeTaskStatus.FAILED), eq(10L), eq(7L), eq(3L),
                eq(ExchangeTaskService.INTERRUPTED_MESSAGE), any(Instant.class));
        // 迁移执行时租户上下文已恢复为各任务所属租户；结束后清理
        assertThat(tenantAtFinish).containsEntry("r1", "tenant-a").containsEntry("r2", "tenant-b");
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    @Test
    void recoveryWithNoInterruptedTasksIsNoop() {
        when(repo.findInterrupted()).thenReturn(List.of());
        recovery.run(null);
        verify(repo, never()).markRunning(any(), any());
        verify(repo, never()).finish(any(), any(), anyLong(), anyLong(), anyLong(), any(), any());
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    // ---------------------------------------------------------------- fixtures

    /** 稳定租户供给（真实装配由 data-starter 提供 TTL 实现）。 */
    private static io.github.luckybearbear.forge.platform.core.CurrentTenantSupplier fixedTenant(String tenantId) {
        return new io.github.luckybearbear.forge.platform.core.CurrentTenantSupplier() {
            @Override public Optional<String> currentTenantId() { return Optional.of(tenantId); }
            @Override public boolean ignore() { return false; }
        };
    }

    private static ExchangeTaskEntity task(String id, String tenantId, ExchangeTaskStatus status,
            long processed, long success, long error) {
        ExchangeTaskEntity task = new ExchangeTaskEntity(ExchangeTaskType.IMPORT, "m");
        task.setId(id);
        task.setTenantId(tenantId);
        task.setStatus(status);
        task.setProcessedRows(processed);
        task.setSuccessRows(success);
        task.setErrorRows(error);
        return task;
    }
}
