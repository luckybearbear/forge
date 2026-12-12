package io.github.luckybearbear.forge.service.exchange.controller.admin;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.core.Result;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.TemplateGenerator;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeAuthorityChecker;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeFileService;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeModelRegistry;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeTaskService;
import io.github.luckybearbear.forge.service.exchange.app.TaskExecutor;
import io.github.luckybearbear.forge.service.exchange.controller.ExcelUploadGuard;
import io.github.luckybearbear.forge.service.exchange.controller.app.CreateExportRequest;
import io.github.luckybearbear.forge.service.exchange.controller.app.ExchangeAppController;
import io.github.luckybearbear.forge.service.exchange.controller.app.ExchangeTaskView;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskType;
import jakarta.validation.Valid;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * admin 面镜像控制器（exchange-web-components 冻结计划 Task 1 / tenant-admin-console-identity
 * Task 6 激活）：URL 与 app 侧逐字同形（{@code /exchange} 根下同 8 端点），双端前缀由包名
 * {@code controller.admin.} 自动映射 {@code /admin-api}（单源 ForgeApiPrefixProperties）；
 * 签名与委托逐字对照 {@link ExchangeAppController}——语义漂移以 app 侧为准、测试钉死。
 *
 * <p><b>守卫结构</b>（冻结原文"类级 {@code exchange:task:view} + imports/exports 方法级覆盖"
 * 在阶段一钉子约束下的等价落地）：admin 面（tenant spec §3.3 钉子断言②）禁止类级+方法级
 * {@code @PreAuthorize} 双声明——方法安全 override 语义（spring-security 7 单注解解析，方法
 * 优先、类级仅回退，非 AND）下双声明会把类级守卫静默替换。本控制器取<b>每端点方法级</b>形态：
 * view 类 6 端点方法级 {@code exchange:task:view}、建任务两端点方法级 {@code exchange:import}/
 * {@code exchange:export}——有效授权面与 app 侧（类级 view + 建任务方法级覆盖）逐端点一致。
 * 结构钉：{@code ExchangeAdminControllerTest} 断言④；HTTP 强制（403/401/415）：
 * {@code ExchangeAdminApiIntegrationTest} 真实 token 形态。PLATFORM authority 无业务码豁免
 * （tenant spec §5 显式拒绝——PLATFORM 无租户上下文），平台 token 打任一端点 403。
 *
 * <p><b>权限分层</b>（同 app 侧）：方法级 view/import/export 门禁先行；模型级 authority 的
 * 双查由 {@link ExchangeTaskService#createImport}/{@code createExport}（经
 * {@link ExchangeAuthorityChecker}）执行；模板下载/取消/文件下载补模型级单查（app 侧
 * javadoc "校验 {平台级码, 模型级码}"——取消与下载含方向解析，见 {@code authorityOf}）。
 * 方法安全（@EnableMethodSecurity）由消费应用 forge-security-starter 激活。
 */
@RestController
@RequestMapping("/exchange")
public class ExchangeAdminController {

    /** xlsx 内容类型（模板生成/下载回读共用）。 */
    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ExchangeTaskService tasks;
    private final ExchangeFileService files;
    private final ExchangeModelRegistry registry;
    private final ExchangeAuthorityChecker authorityChecker;
    private final TaskExecutor executor;

    public ExchangeAdminController(ExchangeTaskService tasks, ExchangeFileService files,
            ExchangeModelRegistry registry, ExchangeAuthorityChecker authorityChecker,
            TaskExecutor executor) {
        this.tasks = tasks;
        this.files = files;
        this.registry = registry;
        this.authorityChecker = authorityChecker;
        this.executor = executor;
    }

    /** 当前租户可用模型列表（key/name/type，key 升序）——委托语义同 app 侧。 */
    @GetMapping("/models")
    @PreAuthorize("hasAuthority('exchange:task:view')")
    public Result<List<ExchangeModelRegistry.ModelSummary>> models() {
        return Result.ok(registry.list());
    }

    /** 下载空模板（样式+下拉）：导入侧优先解析；即时生成不落存储——委托语义同 app 侧。 */
    @GetMapping("/models/{key}/template")
    @PreAuthorize("hasAuthority('exchange:task:view')")
    public ResponseEntity<byte[]> template(@PathVariable String key) {
        ExchangeSheetMeta meta = templateMetaOf(key);
        authorityChecker.require(meta.authority());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TemplateGenerator.generate(meta.rowType(), registry.providersOf(meta.rowType()), out);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("模板_" + meta.name() + ".xlsx", StandardCharsets.UTF_8)
                        .build().toString())
                .contentType(MediaType.parseMediaType(XLSX_CONTENT_TYPE))
                .body(out.toByteArray());
    }

    /** 创建导入任务：守卫单源 → store 源文件 → 建任务（权限双查 + 防重）→ 异步投递。 */
    @PostMapping("/imports")
    @PreAuthorize("hasAuthority('exchange:import')")
    public Result<ExchangeTaskView> createImport(@RequestParam("file") MultipartFile file,
            @RequestParam("modelKey") String modelKey) {
        byte[] content = readAll(file);
        ExcelUploadGuard.requireExcelMagic(content, filenameOf(file));
        ExchangeFileEntity stored = files.store(new ByteArrayInputStream(content),
                filenameOf(file), contentTypeOf(file));
        ExchangeTaskEntity task = tasks.createImport(modelKey, stored.getId());
        executor.submit(task);
        return Result.ok(ExchangeTaskView.from(task));
    }

    /** 创建导出任务（无源文件；modelKey 未注册 EXCH-0400 由服务层拒）。 */
    @PostMapping("/exports")
    @PreAuthorize("hasAuthority('exchange:export')")
    public Result<ExchangeTaskView> createExport(@Valid @RequestBody CreateExportRequest request) {
        ExchangeTaskEntity task = tasks.createExport(request.modelKey());
        executor.submit(task);
        return Result.ok(ExchangeTaskView.from(task));
    }

    /** 任务分页（type/status 可选过滤——枚举名精确匹配）。 */
    @GetMapping("/tasks")
    @PreAuthorize("hasAuthority('exchange:task:view')")
    public Result<List<ExchangeTaskView>> tasks(
            @RequestParam(required = false) ExchangeTaskType type,
            @RequestParam(required = false) ExchangeTaskStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageRequest.of(page, size);
        return Result.ok(tasks.page(type, status, pageable)
                .map(ExchangeTaskView::from).getContent());
    }

    /** 任务详情：不存在/跨租户 → EXCH-0404（404）。 */
    @GetMapping("/tasks/{id}")
    @PreAuthorize("hasAuthority('exchange:task:view')")
    public Result<ExchangeTaskView> task(@PathVariable String id) {
        return Result.ok(ExchangeTaskView.from(tasks.get(id)));
    }

    /** 协作式取消：模型级单查（方向解析）先行，403 优先于状态机冲突语义。 */
    @PutMapping("/tasks/{id}/cancel")
    @PreAuthorize("hasAuthority('exchange:task:view')")
    public Result<Void> cancel(@PathVariable String id) {
        ExchangeTaskEntity task = tasks.get(id);
        authorityChecker.require(authorityOf(task));
        tasks.cancel(id);
        return Result.ok();
    }

    /** 文件下载：模型级单查（方向解析）→ 文件归属校验 → 流式回传。 */
    @GetMapping("/tasks/{id}/files/{fileId}")
    @PreAuthorize("hasAuthority('exchange:task:view')")
    public ResponseEntity<InputStreamResource> download(@PathVariable String id,
            @PathVariable String fileId) {
        ExchangeTaskEntity task = tasks.get(id);
        authorityChecker.require(authorityOf(task));
        if (!fileId.equals(task.getSourceFileId()) && !fileId.equals(task.getResultFileId())
                && !fileId.equals(task.getErrorReportFileId())) {
            throw BusinessException.of(ExchangeErrorCodes.EXCH_NOT_FOUND, fileId).withHttpStatus(404);
        }
        ExchangeFileEntity file = files.open(fileId);
        InputStream content = files.readContent(fileId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.getFilename(), StandardCharsets.UTF_8)
                        .build().toString())
                .contentType(MediaType.parseMediaType(contentTypeOf(file)))
                .body(new InputStreamResource(content));
    }

    // ---------------------------------------------------------------- 内部（照 app 侧镜像）

    /**
     * 任务关联模型的 authority 码（按任务方向解析对应侧模型：IMPORT→importModel /
     * EXPORT→exportModel）——取消/文件下载的模型级单查载体。模型对应侧已下线时 registry 抛
     * EXCH-0400/400——诚实失败优于静默放行（模板下载同款语义）。语义漂移以 app 侧为准。
     */
    private String authorityOf(ExchangeTaskEntity task) {
        return task.getType() == ExchangeTaskType.IMPORT
                ? registry.importModel(task.getModelKey()).meta().authority()
                : registry.exportModel(task.getModelKey()).meta().authority();
    }

    /** 模板模型解析：导入侧优先；双侧皆未注册时 exportModel 抛 EXCH-0400。 */
    private ExchangeSheetMeta templateMetaOf(String key) {
        try {
            return registry.importModel(key).meta();
        } catch (BusinessException notImported) {
            return registry.exportModel(key).meta();
        }
    }

    private static byte[] readAll(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("读取上传文件失败: " + filenameOf(file), e);
        }
    }

    private static String filenameOf(MultipartFile file) {
        String name = file.getOriginalFilename();
        return name == null || name.isBlank() ? "upload" : name;
    }

    private static String contentTypeOf(MultipartFile file) {
        String type = file.getContentType();
        return type == null || type.isBlank() ? MediaType.APPLICATION_OCTET_STREAM_VALUE : type;
    }

    private static String contentTypeOf(ExchangeFileEntity file) {
        String type = file.getContentType();
        return type == null || type.isBlank() ? MediaType.APPLICATION_OCTET_STREAM_VALUE : type;
    }
}
