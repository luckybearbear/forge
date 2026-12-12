package io.github.luckybearbear.forge.service.exchange.controller.admin;

import io.github.luckybearbear.forge.platform.core.BusinessException;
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
import io.github.luckybearbear.forge.service.exchange.controller.ExcelUploadGuard;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskType;
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ExchangeAdminController} 单测（exchange-web-components 冻结计划 Task 1 Step 3）：
 * 照 {@code ExchangeAppControllerTest} 骨架（mock 五依赖 + 真实例 {@link ExchangeAuthorityChecker}
 * + SecurityContext 填 {@link ForgeAuthentication}）。钉四件事：
 *
 * <ul>
 * <li>① 取消/下载的模型级单查<b>方向解析</b>同 app 侧语义（IMPORT→importModel / EXPORT→
 *     exportModel），403 先于状态机与文件归属校验；</li>
 * <li>② 导入端点调 {@link ExcelUploadGuard#requireExcelMagic}——对 {@code .xlsm} 内容抛 415
 *     且 {@code files.store} 不被调（单源守卫在 admin 端同样生效，Review Focus 5）；</li>
 * <li>③ happy path：持模型 authority 放行至状态机；</li>
 * <li>④ <b>守卫结构钉</b>：类级不得挂 {@code @PreAuthorize}（admin 面钉子断言②禁双声明）+
 *     8 端点方法级业务码逐一同构 app 侧有效语义（冻结原文"类级 view + 方法级覆盖"在 admin 面
 *     双声明禁令下的等价落地——见控制器 javadoc）。</li>
 * </ul>
 *
 * <p>类级/方法级 {@code @PreAuthorize} 的 HTTP 强制（403）不在本单测可达——方法安全由消费端
 * 装配激活（T15 裁定"403 断言留装配侧"），真实链断言见
 * {@code ExchangeAdminApiIntegrationTest}。
 */
class ExchangeAdminControllerTest {

    private static final String TASK_ID = "task-1";
    private static final String TENANT = "t-unit";
    private static final String USER_TYPE_MEMBER = "MEMBER";
    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ExchangeTaskService tasks = mock(ExchangeTaskService.class);
    private final ExchangeFileService files = mock(ExchangeFileService.class);
    private final ExchangeModelRegistry registry = mock(ExchangeModelRegistry.class);
    private final TaskExecutor executor = mock(TaskExecutor.class);

    /** 被测控制器：权限校验器用真实例（SecurityContext 驱动），其余依赖 mock。 */
    private final ExchangeAdminController controller = new ExchangeAdminController(tasks, files,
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

    // ---- ① 403 先于状态机；IMPORT 方向解析 ----

    @Test
    void cancelRejectsUserWithoutModelAuthorityBeforeStateMachine() {
        authenticateAs(Set.of("exchange:task:view")); // 方法级 view 已过（@PreAuthorize 由装配侧激活），无 it:import
        ExchangeTaskEntity task = taskOf(ExchangeTaskType.IMPORT);
        when(tasks.get(TASK_ID)).thenReturn(task);

        assertThatThrownBy(() -> controller.cancel(TASK_ID))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(registry).importModel("it"); // 方向：IMPORT 任务查导入侧模型
        verify(registry, never()).exportModel(anyString());
        verify(tasks, never()).cancel(anyString()); // 403 优先于状态机冲突语义（EXCH-0409 不可达）
    }

    // ---- ① EXPORT 方向解析（对照：不查导入侧） ----

    @Test
    void cancelResolvesModelByTaskDirection() {
        authenticateAs(Set.of("exchange:task:view"));
        when(tasks.get(TASK_ID)).thenReturn(taskOf(ExchangeTaskType.EXPORT));

        assertThatThrownBy(() -> controller.cancel(TASK_ID))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(registry).exportModel("it"); // 方向：EXPORT 任务查导出侧模型
        verify(registry, never()).importModel(anyString());
    }

    // ---- ① 下载端点：单查先于文件归属校验（EXCH-0404 不可达） ----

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

    // ---- ② 导入端点：守卫单源先于文件落库（.xlsm → 415，store 不被调） ----

    @Test
    void importRejectsMacroContainerBeforeFileStore() {
        authenticateAs(Set.of("exchange:task:view", "exchange:import", "it:import"));
        MockMultipartFile xlsm = new MockMultipartFile("file", "macro.xlsm", XLSX_MIME,
                new byte[] {0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x06, 0x00}); // zip 魔数合法

        assertThatThrownBy(() -> controller.createImport(xlsm, "it"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.errorCode().code()).isEqualTo("EXCH-0415");
                    assertThat(be.httpStatus()).isEqualTo(415);
                });
        verify(files, never()).store(any(), anyString(), anyString()); // 守卫在先，源文件不落库
        verify(tasks, never()).createImport(anyString(), anyString());
        verify(executor, never()).submit(any());
    }

    // ---- ③ happy path：持模型 authority → 放行至状态机 ----

    @Test
    void cancelPassesWithModelAuthority() {
        authenticateAs(Set.of("exchange:task:view", "it:import"));
        when(tasks.get(TASK_ID)).thenReturn(taskOf(ExchangeTaskType.IMPORT));

        assertThatCode(() -> controller.cancel(TASK_ID)).doesNotThrowAnyException();
        verify(tasks).cancel(TASK_ID);
    }

    // ---- ④ 守卫结构钉：类级禁挂 + 8 端点方法级业务码逐一同构 app 侧有效语义 ----

    @Test
    void adminFaceGuardStructurePinsPerMethodBusinessCodes() {
        // 类级不得挂 @PreAuthorize：admin 面钉子断言②（双声明=方法级覆盖类级，类级守卫被替换）
        assertThat(AnnotatedElementUtils.findMergedAnnotation(ExchangeAdminController.class,
                PreAuthorize.class)).isNull();

        Map<String, String> expected = new LinkedHashMap<>();
        for (String view : List.of("models", "template", "tasks", "task", "cancel", "download")) {
            expected.put(view, "hasAuthority('exchange:task:view')");
        }
        expected.put("createImport", "hasAuthority('exchange:import')");
        expected.put("createExport", "hasAuthority('exchange:export')");

        List<Method> endpoints = Arrays.stream(ExchangeAdminController.class.getDeclaredMethods())
                .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class))
                .toList();
        assertThat(endpoints).as("8 端点全数在场").hasSize(expected.size());
        for (Method endpoint : endpoints) {
            PreAuthorize preAuthorize = AnnotatedElementUtils.findMergedAnnotation(endpoint,
                    PreAuthorize.class);
            assertThat(preAuthorize).as("端点 %s 须方法级 @PreAuthorize", endpoint.getName()).isNotNull();
            assertThat(preAuthorize.value()).as("端点 %s 业务码", endpoint.getName())
                    .isEqualTo(expected.get(endpoint.getName()));
        }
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
