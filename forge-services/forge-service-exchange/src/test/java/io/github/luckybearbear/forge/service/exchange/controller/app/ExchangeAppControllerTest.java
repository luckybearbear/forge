package io.github.luckybearbear.forge.service.exchange.controller.app;

import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.platform.security.auth.ForgeAuthentication;
import io.github.luckybearbear.forge.platform.security.token.StoredToken;
import io.github.luckybearbear.forge.platform.security.token.TokenGrant;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeAuthorityChecker;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeFileService;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeModelRegistry;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeTaskService;
import io.github.luckybearbear.forge.service.exchange.app.TaskExecutor;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskType;
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 取消/文件下载端点的模型级单查单测（T17 补齐 spec §7.2 传导缺口的行为钉子）：既有
 * {@code ExchangeFlowIntegrationTest} 各用户均持模型 authority（happy path 覆盖 + 方向解析
 * 错误会连带变红），但 403 拦截路径在 MockMvc（addFilters=false，无 security 翻译链）下不可
 * HTTP 断言（T15 裁定"403 断言留装配侧"，demo 冒烟覆盖类级 403）——本单测直调控制器钉三件事：
 * ① 403（AccessDeniedException）先于状态机（tasks.cancel 不被调）；② authorityOf 按任务
 * <b>方向</b>解析对应侧模型（IMPORT→importModel / EXPORT→exportModel）；③ 下载端点单查先于
 * 文件归属校验（files.open 不被调）。权限校验器用真实例（SecurityContextHolder 填
 * ForgeAuthentication，TokenAuthFilter 同构——与集成测试 asUser 同款）。
 */
class ExchangeAppControllerTest {

    private static final String TASK_ID = "task-1";
    private static final String TENANT = "t-unit";
    private static final String USER_TYPE_MEMBER = "MEMBER";

    private final ExchangeTaskService tasks = mock(ExchangeTaskService.class);
    private final ExchangeFileService files = mock(ExchangeFileService.class);
    private final ExchangeModelRegistry registry = mock(ExchangeModelRegistry.class);
    private final TaskExecutor executor = mock(TaskExecutor.class);

    /** 被测控制器：权限校验器用真实例（SecurityContext 驱动），其余依赖 mock。 */
    private final ExchangeAppController controller = new ExchangeAppController(tasks, files,
            registry, new ExchangeAuthorityChecker(), executor);

    private final ImportModel importModel = mock(ImportModel.class);
    private final ExportModel exportModel = mock(ExportModel.class);

    @BeforeEach
    void stubRegistry() {
        when(registry.importModel("it")).thenReturn(importModel);
        when(registry.exportModel("it")).thenReturn(exportModel);
        when(importModel.meta()).thenReturn(new ExchangeSheetMeta("it", "IT行",
                Object.class, WriteMode.UPSERT, "code", "it:import"));
        when(exportModel.meta()).thenReturn(new ExchangeSheetMeta("it", "IT行",
                Object.class, WriteMode.UPSERT, "code", "it:export"));
    }

    @AfterEach
    void clearContexts() {
        SecurityContextHolder.clearContext();
        TenantContextHolder.clear();
    }

    // ---- ① 403 先于状态机；② IMPORT 方向解析 ----

    @Test
    void cancelRejectsUserWithoutModelAuthorityBeforeStateMachine() {
        authenticateAs(Set.of("exchange:task:view")); // 类级语义已过（@PreAuthorize 由装配侧激活），无 it:import
        ExchangeTaskEntity task = taskOf(ExchangeTaskType.IMPORT);
        when(tasks.get(TASK_ID)).thenReturn(task);

        assertThatThrownBy(() -> controller.cancel(TASK_ID))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(registry).importModel("it"); // 方向：IMPORT 任务查导入侧模型
        verify(registry, never()).exportModel(anyString());
        verify(tasks, never()).cancel(anyString()); // 403 优先于状态机冲突语义（EXCH-0409 不可达）
    }

    // ---- ② EXPORT 方向解析（对照：不查导入侧） ----

    @Test
    void cancelResolvesModelByTaskDirection() {
        authenticateAs(Set.of("exchange:task:view"));
        when(tasks.get(TASK_ID)).thenReturn(taskOf(ExchangeTaskType.EXPORT));

        assertThatThrownBy(() -> controller.cancel(TASK_ID))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(registry).exportModel("it"); // 方向：EXPORT 任务查导出侧模型
        verify(registry, never()).importModel(anyString());
    }

    // ---- ③ 下载端点：单查先于文件归属校验（EXCH-0404 不可达） ----

    @Test
    void downloadChecksModelAuthorityBeforeFileOwnership() {
        authenticateAs(Set.of("exchange:task:view"));
        ExchangeTaskEntity task = taskOf(ExchangeTaskType.IMPORT);
        task.setSourceFileId("f-src");
        when(tasks.get(TASK_ID)).thenReturn(task);

        // fileId 不归属该任务——若无模型级单查，此处应是 EXCH-0404 业务异常而非 403
        assertThatThrownBy(() -> controller.download(TASK_ID, "f-stray"))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(files, never()).open(anyString());
        verify(files, never()).readContent(anyString());
    }

    // ---- happy path：持模型 authority → 放行至状态机 ----

    @Test
    void cancelPassesWithModelAuthority() {
        authenticateAs(Set.of("exchange:task:view", "it:import"));
        when(tasks.get(TASK_ID)).thenReturn(taskOf(ExchangeTaskType.IMPORT));

        assertThatCode(() -> controller.cancel(TASK_ID)).doesNotThrowAnyException();
        verify(tasks).cancel(TASK_ID);
    }

    // ---------------------------------------------------------------- helpers

    private static ExchangeTaskEntity taskOf(ExchangeTaskType type) {
        ExchangeTaskEntity task = new ExchangeTaskEntity(type, "it");
        task.setStatus(ExchangeTaskStatus.PENDING);
        return task;
    }

    private static void authenticateAs(Set<String> authorities) {
        TenantContextHolder.setTenantId(TENANT);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(ForgeAuthentication.of(
                new StoredToken("raw-unit",
                        new TokenGrant("u-unit", TENANT, USER_TYPE_MEMBER, authorities),
                        Instant.now().plus(Duration.ofMinutes(5))),
                "raw-unit"));
        SecurityContextHolder.setContext(context);
    }
}
