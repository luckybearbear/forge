package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeTaskCompleted;
import io.github.luckybearbear.forge.platform.excel.ErrorReportWriter;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.ImportChunkHandler;
import io.github.luckybearbear.forge.platform.excel.ImportParser;
import io.github.luckybearbear.forge.platform.excel.RowResult;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskRepository;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import jakarta.validation.Validator;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 导入执行管线（spec §6.4）：markRunning → 读源文件 → {@link ImportParser} 流式解析分批回调
 * （每 chunk：取消探针 → UPSERT 前置查询 → {@link ExchangeChunkService} REQUIRES_NEW 批事务 →
 * bumpProgress 增量）→ 错误行聚合 {@link ErrorReportWriter} → store 错误报告 →
 * finish(SUCCESS|PARTIAL_SUCCESS) + 发布 {@link ExchangeTaskCompleted}。
 *
 * <p><b>事务单元（T13 事实适配）</b>：执行器直接注入 {@link ExchangeTaskRepository} 并自带事务，
 * 但<b>不用类内 @Transactional 注解</b>——run 是长管线（绝不可整段一个事务），而 markRunning/
 * bumpProgress/finish 若声明为同类 @Transactional 方法，从 run 内调用属自调用、不经代理即无事务
 * （@Modifying 无事务抛 TransactionRequiredException）。故以 {@link TransactionTemplate} 显式
 * 圈出三个短事务单元：起步迁移、每 chunk 进度直更、终态迁移+事件发布（发布与 finish 同事务，
 * AFTER_COMMIT 投递，照 TenantService 先例）。批落库事务归 {@link ExchangeChunkService}
 * （REQUIRES_NEW）。
 *
 * <p><b>计数语义</b>：bumpProgress 为增量累加（t.x = t.x + :delta）且绕过实体直更——finish 的
 * 终值取自运行器本地累计，<b>绝不回读实体计数列</b>（同事务 bump 后读到的是旧快照）。markRunning/
 * finish 返回 0 行即状态已被并发迁移（取消/终态），执行器据此退出且不发布事件。
 *
 * <p><b>租户（worker 模式）</b>：入口按任务行 setTenantId（执行器已在 worker 上重放提交时点
 * 租户，本类再设一次幂等），finally clear；仓储 JPQL 的判别式改写据此获得行级租户守护。
 */
@Service
public class ExchangeImportRunner {

    private static final Logger log = LoggerFactory.getLogger(ExchangeImportRunner.class);

    /** xlsx 内容类型（错误报告/导出产物 store 与下载回读共用）。 */
    static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** error_message 列宽（V202611191000 建表），超长截断保终态迁移不因列宽失败。 */
    private static final int MAX_MESSAGE_LENGTH = 1024;

    private final ExchangeTaskRepository tasks;
    private final ExchangeModelRegistry registry;
    private final ExchangeFileService fileService;
    private final ExchangeChunkService chunkService;
    private final Validator validator;
    private final ExchangeProperties properties;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;

    public ExchangeImportRunner(ExchangeTaskRepository tasks, ExchangeModelRegistry registry,
            ExchangeFileService fileService, ExchangeChunkService chunkService, Validator validator,
            ExchangeProperties properties, TransactionTemplate transactions,
            ApplicationEventPublisher events) {
        this.tasks = tasks;
        this.registry = registry;
        this.fileService = fileService;
        this.chunkService = chunkService;
        this.validator = validator;
        this.properties = properties;
        this.transactions = transactions;
        this.events = events;
    }

    /**
     * 执行导入任务（worker 线程，租户上下文由执行器重放）：0 行 markRunning（已取消/终态）静默
     * 退出；任何异常 → finish(FAILED, 消息)（已提交批不回滚，部分入库如实反映为计数）。
     */
    public void run(String taskId) {
        ExchangeTaskEntity task = tasks.findById(taskId)
                .orElseThrow(() -> new IllegalStateException("exchange task not found: " + taskId));
        TenantContextHolder.setTenantId(task.getTenantId());
        Counters counters = new Counters();
        try {
            if (markRunning(taskId) == 0) {
                log.info("导入任务已被并发迁移（取消/终态），执行器退出: {}", taskId);
                return;
            }
            doImport(task, counters);
        } catch (Exception e) {
            log.error("导入任务执行失败: {}", taskId, e);
            finishAndPublish(task, ExchangeTaskStatus.FAILED, counters, messageOf(e));
        } finally {
            TenantContextHolder.clear();
        }
    }

    // ---------------------------------------------------------------- 管线

    private void doImport(ExchangeTaskEntity task, Counters counters) {
        ImportModel<?> model = registry.importModel(task.getModelKey());
        List<RowResult<?>> errorRows = new ArrayList<>();
        try (InputStream in = fileService.readContent(task.getSourceFileId())) {
            new ImportParser(properties.getChunkSize(),
                    (int) Math.min(properties.getMaxRows(), Integer.MAX_VALUE))
                    .parseRows(in, model.meta(), registry.providersOf(model.meta().rowType()),
                            validator, chunkHandler(task.getId(), model, counters, errorRows));
        } catch (IOException e) {
            throw new UncheckedIOException("读取导入源文件流失败: " + task.getSourceFileId(), e);
        }
        if (cancelObserved(task.getId())) {
            log.info("导入任务已取消，跳过错误报告与终态迁移（行已是 CANCELED）: {}", task.getId());
            return;
        }
        storeErrorReport(task, model.meta().rowType(), errorRows);
        finishAndPublish(task,
                errorRows.isEmpty() ? ExchangeTaskStatus.SUCCESS : ExchangeTaskStatus.PARTIAL_SUCCESS,
                counters, null);
    }

    /** 单 chunk 处理：取消探针（false=停止后续投递）→ UPSERT 前置查询 → 批事务 → 进度增量。 */
    private <T> ImportChunkHandler<T> chunkHandler(
            String taskId, ImportModel<T> model, Counters counters, List<RowResult<?>> errorRows) {
        return chunk -> {
            if (cancelObserved(taskId)) {
                return false;
            }
            List<T> validRows = new ArrayList<>();
            for (RowResult<T> result : chunk) {
                if (result.valid()) {
                    validRows.add(result.row());
                } else {
                    errorRows.add(result);
                }
            }
            if (model.meta().writeMode() == WriteMode.UPSERT && !validRows.isEmpty()) {
                // spec §4：loadExisting 为 UPSERT 前置查询（INSERT_ONLY 不调用）——业务键集自
                // meta.businessKey 反射取值；存量合并判断与落库归属模型实现（saveBatch 自决
                // 新插入/按键更新），执行器不解释存量行
                model.loadExisting(businessKeys(model.meta(), validRows));
            }
            chunkService.saveChunk(model, validRows);
            long errorCount = chunk.size() - validRows.size();
            bumpProgress(taskId, chunk.size(), validRows.size(), errorCount);
            counters.add(chunk.size(), validRows.size(), errorCount);
            return true;
        };
    }

    /** 错误行回写为报告 xlsx 并 store（文件名钦定格式），文件 id 关联回任务行。 */
    private void storeErrorReport(ExchangeTaskEntity task, Class<?> rowType,
            List<RowResult<?>> errorRows) {
        if (errorRows.isEmpty()) {
            return;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ErrorReportWriter.write(rowType, errorRows, out);
        ExchangeFileEntity report = fileService.store(new ByteArrayInputStream(out.toByteArray()),
                "错误报告_" + task.getModelKey() + "_" + task.getId() + ".xlsx", XLSX_CONTENT_TYPE);
        attach(task.getId(), ExchangeTaskEntity::setErrorReportFileId, report.getId());
    }

    // ---------------------------------------------------------------- 状态机短事务单元

    /** PENDING→RUNNING 起步迁移；0 行 = 已被取消/终态。 */
    private int markRunning(String taskId) {
        Integer updated = transactions.execute(status -> tasks.markRunning(taskId, Instant.now()));
        return updated == null ? 0 : updated;
    }

    /** 每 chunk 进度增量直更（增量语义：t.x = t.x + :delta，传本批增量非累计值）。 */
    private void bumpProgress(String taskId, long processed, long success, long error) {
        transactions.executeWithoutResult(
                status -> tasks.bumpProgress(taskId, processed, success, error));
    }

    /**
     * 终态迁移 + 完成事件发布（同一事务单元；发布经 AFTER_COMMIT 投递，照 TenantService 先例）。
     * finish 返回 0（已被取消/终态）时不发布——取消路径的事件归属取消方，不重复通知。
     */
    private void finishAndPublish(ExchangeTaskEntity task, ExchangeTaskStatus status,
            Counters counters, String errorMessage) {
        String message = truncate(errorMessage);
        transactions.executeWithoutResult(txStatus -> {
            if (tasks.finish(task.getId(), status, counters.processed, counters.success,
                    counters.error, message, Instant.now()) == 1) {
                events.publishEvent(new ExchangeTaskCompleted(task.getTenantId(), task.getId(),
                        task.getType().name(), task.getModelKey(), status.name(),
                        counters.success, counters.error, Instant.now()));
            } else {
                log.info("导入任务终态迁移 0 行（已被取消/已终态），跳过完成事件: {}", task.getId());
            }
        });
    }

    /**
     * 文件 id 关联回任务行：finish 的 @Modifying 签名不携带文件列（T13 既定），此处以新事务
     * 重新加载行（bulk 更新不触碰 version，重读-改-存无乐观锁冲突）后落 error_report/result 列，
     * 时序在 finish 之前（状态守卫仍 RUNNING；中途崩溃则任务留 RUNNING 由启动恢复置 FAILED，
     * 已关联文件随保留期清理）。
     */
    private void attach(String taskId, BiConsumer<ExchangeTaskEntity, String> setter, String fileId) {
        if (fileId == null) {
            return;
        }
        transactions.executeWithoutResult(txStatus -> tasks.findById(taskId).ifPresent(fresh -> {
            setter.accept(fresh, fileId);
            tasks.save(fresh);
        }));
    }

    /** 取消探针：行不可见（软删/跨租户异常）同样视为停止信号。 */
    private boolean cancelObserved(String taskId) {
        return tasks.findById(taskId)
                .map(task -> task.getStatus() == ExchangeTaskStatus.CANCELED)
                .orElse(true);
    }

    // ---------------------------------------------------------------- 内部

    /** meta.businessKey 字段反射取值（空值/空白声明跳过——无键模型不做前置查询）。 */
    private static Collection<String> businessKeys(ExchangeSheetMeta meta, List<?> rows) {
        String fieldName = meta.businessKey();
        if (fieldName == null || fieldName.isBlank()) {
            return List.of();
        }
        Field field = fieldOf(meta.rowType(), fieldName);
        return rows.stream()
                .map(row -> valueOf(field, row))
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .toList();
    }

    private static Field fieldOf(Class<?> rowType, String name) {
        try {
            Field field = rowType.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("行类型缺少业务键字段: " + name, e);
        }
    }

    private static Object valueOf(Field field, Object row) {
        try {
            return field.get(row);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("无法访问业务键字段: " + field.getName(), e);
        }
    }

    private static String messageOf(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.toString();
    }

    private static String truncate(String message) {
        if (message == null || message.length() <= MAX_MESSAGE_LENGTH) {
            return message;
        }
        return message.substring(0, MAX_MESSAGE_LENGTH);
    }

    /** 运行器本地计数（bump 增量与 finish 终值同源；绝不回读实体计数列——bulk 直更后是旧快照）。 */
    private static final class Counters {
        private long processed;
        private long success;
        private long error;

        void add(long processed, long success, long error) {
            this.processed += processed;
            this.success += success;
            this.error += error;
        }
    }
}
