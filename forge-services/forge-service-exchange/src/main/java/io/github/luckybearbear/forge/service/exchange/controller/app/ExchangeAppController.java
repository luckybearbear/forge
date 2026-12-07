package io.github.luckybearbear.forge.service.exchange.controller.app;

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
 * 引入引出任务中心接口（spec §7.1，双端前缀自动前插 /app-api）：模型列表/模板下载/建导入/
 * 建导出/任务分页/详情/取消/文件下载 8 端点。控制器薄层照 OrgUnitAppController——校验 + Result
 * 包装，业务语义（权限双查/防重/状态机/错误码）全在 app 服务。
 *
 * <p><b>权限分层</b>：类级 {@code exchange:task:view} 放行列表/详情/取消/下载；建任务端点方法级
 * 覆盖 {@code exchange:import}/{@code exchange:export}（功能级）——模型级 authority 的双查由
 * {@link ExchangeTaskService#createImport}/{@code createExport}（经 {@link ExchangeAuthorityChecker}）
 * 执行；模板下载/取消/文件下载补模型级单查（spec §7.2"校验 {平台级码, 模型级码}"——平台级即
 * 类级 view 门禁；T17 补齐 spec→计划传导缺口：取消与下载此前仅类级门禁）。方法安全
 * （@EnableMethodSecurity）由消费应用 forge-security-starter 激活。
 *
 * <p><b>上传入口守卫</b>（spec §9 宏/白名单裁定）：magic number 白名单 {@code 50 4B}（xlsx/zip）
 * 或 {@code D0 CF 11 E0}（xls OLE2），非白名单 EXCH-0415（HTTP 415），不只看扩展名；大小上限
 * 由 {@link ExchangeFileService#store} 二道封顶（EXCH-0415）。
 */
@RestController
@RequestMapping("/exchange")
@PreAuthorize("hasAuthority('exchange:task:view')")
public class ExchangeAppController {

    /** xlsx 内容类型（模板生成/下载回读共用）。 */
    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ExchangeTaskService tasks;
    private final ExchangeFileService files;
    private final ExchangeModelRegistry registry;
    private final ExchangeAuthorityChecker authorityChecker;
    private final TaskExecutor executor;

    public ExchangeAppController(ExchangeTaskService tasks, ExchangeFileService files,
            ExchangeModelRegistry registry, ExchangeAuthorityChecker authorityChecker,
            TaskExecutor executor) {
        this.tasks = tasks;
        this.files = files;
        this.registry = registry;
        this.authorityChecker = authorityChecker;
        this.executor = executor;
    }

    /** 当前租户可用模型列表（key/name/type，key 升序）。 */
    @GetMapping("/models")
    public Result<List<ExchangeModelRegistry.ModelSummary>> models() {
        return Result.ok(registry.list());
    }

    /**
     * 下载空模板（样式+下拉）：导入侧优先解析（模板为导入物料），仅导出侧注册的模型亦可取
     * （列模型同源）；即时生成不落存储。
     */
    @GetMapping("/models/{key}/template")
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

    /**
     * 创建导入任务：magic number 白名单校验 → store 源文件（元数据行 + 存储本体）→
     * {@link ExchangeTaskService#createImport}（registry 解析 + 权限双查 + 防重）→
     * {@link TaskExecutor#submit} 异步投递（满载留 PENDING 由启动恢复兜底）。
     */
    @PostMapping("/imports")
    @PreAuthorize("hasAuthority('exchange:import')")
    public Result<ExchangeTaskView> createImport(@RequestParam("file") MultipartFile file,
            @RequestParam("modelKey") String modelKey) {
        byte[] content = readAll(file);
        requireExcelMagic(content, filenameOf(file));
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

    /** 任务分页（type/status 可选过滤——枚举名精确匹配，非法值 400 由类型不匹配处理）。 */
    @GetMapping("/tasks")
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
    public Result<ExchangeTaskView> task(@PathVariable String id) {
        return Result.ok(ExchangeTaskView.from(tasks.get(id)));
    }

    /**
     * 协作式取消：PENDING/RUNNING→CANCELED 静默成功；不存在 404 / 已终态 409（EXCH-0409）。
     * 模型级单查（spec §7.2）先行——403（FORGE-0403）优先于状态机冲突语义。
     */
    @PutMapping("/tasks/{id}/cancel")
    public Result<Void> cancel(@PathVariable String id) {
        ExchangeTaskEntity task = tasks.get(id);
        authorityChecker.require(authorityOf(task));
        tasks.cancel(id);
        return Result.ok();
    }

    /**
     * 文件下载（源文件/错误报告/导出产物）：模型级单查（spec §7.2）→ 文件归属校验——fileId
     * 须为该任务三 file_id 列之一（source/result/errorReport），否则 EXCH-0404（404）；
     * content-type 与文件名回读 exchange_file 元数据行，本体经 {@link InputStreamResource}
     * 流式回传。
     */
    @GetMapping("/tasks/{id}/files/{fileId}")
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

    // ---------------------------------------------------------------- 内部

    /**
     * 任务关联模型的 authority 码（按任务方向解析对应侧模型：IMPORT→importModel /
     * EXPORT→exportModel）：取消/文件下载的模型级单查载体（spec §7.2——平台级即类级
     * exchange:task:view 门禁先行）。模型对应侧已下线（未注册）时 registry 抛 EXCH-0400/400
     * ——取消/下载对已下线模型的历史任务不可用，诚实失败优于静默放行（模板下载同款语义）。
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

    /**
     * 上传双守卫（spec §9 宏拒绝裁定）：① 扩展名白名单 {@code .xlsx/.xls}（大小写不敏感）——
     * 宏容器（.xlsm/.xltm）同为 zip 魔数，仅凭 magic number 放行即绕过宏拒绝；② magic number
     * {@code 50 4B}（zip）或 {@code D0 CF 11 E0}（xls OLE2）——不只看扩展名。任一不满足
     * EXCH-0415（HTTP 415）。
     */
    private static void requireExcelMagic(byte[] content, String filename) {
        String lower = filename.toLowerCase();
        if (!lower.endsWith(".xlsx") && !lower.endsWith(".xls")) {
            throw BusinessException.of(ExchangeErrorCodes.EXCH_FILE_REJECTED, filename)
                    .withHttpStatus(415);
        }
        boolean zip = content.length >= 2
                && (content[0] & 0xFF) == 0x50 && (content[1] & 0xFF) == 0x4B;
        boolean ole2 = content.length >= 4
                && (content[0] & 0xFF) == 0xD0 && (content[1] & 0xFF) == 0xCF
                && (content[2] & 0xFF) == 0x11 && (content[3] & 0xFF) == 0xE0;
        if (!zip && !ole2) {
            throw BusinessException.of(ExchangeErrorCodes.EXCH_FILE_REJECTED, filename)
                    .withHttpStatus(415);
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
