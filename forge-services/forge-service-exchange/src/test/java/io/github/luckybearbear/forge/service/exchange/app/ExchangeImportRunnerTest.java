package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeTaskCompleted;
import io.github.luckybearbear.forge.platform.excel.ColumnOption;
import io.github.luckybearbear.forge.platform.excel.ColumnSelectProvider;
import io.github.luckybearbear.forge.platform.excel.ExchangeColumn;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheet;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskRepository;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskType;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 导入执行器全状态走查（计划 1092-1122 测试模板为权威，两处照 T13 同源勘误适配实际 API：
 * ① finish 的 status 形参为 {@link ExchangeTaskStatus} 枚举（Hibernate 7.4 枚举路径绑 String 抛
 * QueryArgumentException）；② 模板的 mock 桩全 matcher 化）。覆盖：部分成功（错误报告 store +
 * 事件 + UPSERT 前置查询 + 标签回写）/ 全成功（无报告）/ markRunning 0 行退出（已取消）/
 * chunk 前取消观测停止 / 源文件读取异常 FAILED（事件照契约"终态发布"语义）。
 */
class ExchangeImportRunnerTest {

    private static final String TASK_ID = "task-1";
    private static final String TENANT = "t1";
    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** 样例行 POJO（fesod newInstance 反射要求 public；无 Bean Validation 约束——行错误由非法标签单通道产生）。 */
    @ExchangeSheet(key = "m", name = "M")
    public static class Row {
        @ExcelProperty("编码") String code;
        @ExchangeColumn(optionsProvider = "st") @ExcelProperty("状态") String status;

        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }

    static class StatusProvider implements ColumnSelectProvider {
        @Override public String getName() { return "st"; }
        @Override public List<ColumnOption> getOptions() {
            return List.of(new ColumnOption("在用", "ENABLED"), new ColumnOption("停用", "DISABLED"));
        }
    }

    /** 记录型导入模型：UPSERT 前置查询的键与 saveBatch 收到的行均可断言。 */
    static class RecordingImportModel implements ImportModel<Row> {
        final List<String> loadedKeys = new ArrayList<>();
        final List<List<Row>> batches = new ArrayList<>();

        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("m", "M", Row.class, WriteMode.UPSERT, "code", "m:import");
        }
        @Override public Map<String, Row> loadExisting(Collection<String> keys) {
            loadedKeys.addAll(keys);
            return Map.of();
        }
        @Override public void saveBatch(List<Row> rows) {
            batches.add(List.copyOf(rows));
        }
    }

    ExchangeTaskRepository repo;
    ExchangeFileService fileService;
    ApplicationEventPublisher publisher;
    RecordingImportModel model;
    ExchangeImportRunner runner;
    final AtomicReference<String> tenantAtFinish = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        repo = mock(ExchangeTaskRepository.class);
        fileService = mock(ExchangeFileService.class);
        publisher = mock(ApplicationEventPublisher.class);
        model = new RecordingImportModel();
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        runner = new ExchangeImportRunner(repo, new ExchangeModelRegistry(
                List.of(model), List.of(), List.of(new StatusProvider())),
                fileService, new ExchangeChunkService(), validator, new ExchangeProperties(),
                new TransactionTemplate(mock(PlatformTransactionManager.class)), publisher);
        when(repo.findById(TASK_ID)).thenReturn(Optional.of(task(ExchangeTaskStatus.PENDING)));
        when(repo.markRunning(eq(TASK_ID), any(Instant.class))).thenReturn(1);
        when(repo.finish(any(), any(), anyLong(), anyLong(), anyLong(), any(), any(Instant.class)))
                .thenAnswer(invocation -> {
                    tenantAtFinish.set(TenantContextHolder.getTenantId().orElse(null));
                    return 1;
                });
        when(fileService.store(any(InputStream.class), anyString(), anyString()))
                .thenAnswer(invocation -> file("report-1", invocation.getArgument(1)));
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void partialSuccessStoresErrorReportAndPublishesEvent() throws Exception {
        when(fileService.readContent("f-1"))
                .thenReturn(new ByteArrayInputStream(xlsx(
                        new String[] {"M01", "在用"},
                        new String[] {"M02", "停用"},
                        new String[] {"M03", "随便写"})));

        runner.run(TASK_ID);

        // 终态迁移：3 处理 / 2 成功 / 1 错误 / 无失败消息（T13 勘误：status 为枚举）
        verify(repo).finish(eq(TASK_ID), eq(ExchangeTaskStatus.PARTIAL_SUCCESS),
                eq(3L), eq(2L), eq(1L), isNull(), any(Instant.class));
        // 错误报告已 store：文件名钦定格式，内容为真 xlsx（PK 魔数，ErrorReportWriter 真跑）
        ArgumentCaptor<InputStream> report = ArgumentCaptor.forClass(InputStream.class);
        verify(fileService).store(report.capture(), eq("错误报告_m_" + TASK_ID + ".xlsx"), eq(XLSX_MIME));
        assertThat(report.getValue().readNBytes(2)).containsExactly(0x50, 0x4B);
        // UPSERT 前置查询收到的业务键 = 合法行键；saveBatch 收到合法行且标签已回写为值
        assertThat(model.loadedKeys).containsExactly("M01", "M02");
        assertThat(model.batches).hasSize(1);
        assertThat(model.batches.get(0)).hasSize(2);
        assertThat(model.batches.get(0).get(0).getStatus()).isEqualTo("ENABLED");
        assertThat(model.batches.get(0).get(1).getStatus()).isEqualTo("DISABLED");
        // 进度：单 chunk（3 行 < 500）增量一次
        verify(repo, times(1)).bumpProgress(eq(TASK_ID), eq(3L), eq(2L), eq(1L));
        // 错误报告文件已关联至任务行
        verify(repo).save(org.mockito.ArgumentMatchers.argThat(
                t -> t instanceof ExchangeTaskEntity
                        && "report-1".equals(((ExchangeTaskEntity) t).getErrorReportFileId())));
        // 完成事件已发布（成功 2 / 错误 1 / 租户与终态名回填）
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, times(1)).publishEvent(events.capture());
        assertThat(events.getValue()).isInstanceOf(ExchangeTaskCompleted.class);
        ExchangeTaskCompleted evt = (ExchangeTaskCompleted) events.getValue();
        assertThat(evt.successRows()).isEqualTo(2);
        assertThat(evt.errorRows()).isEqualTo(1);
        assertThat(evt.tenantId()).isEqualTo(TENANT);
        assertThat(evt.taskId()).isEqualTo(TASK_ID);
        assertThat(evt.type()).isEqualTo("IMPORT");
        assertThat(evt.status()).isEqualTo("PARTIAL_SUCCESS");
        // worker 模式：finish 执行时点租户上下文已恢复；结束后 TTL 清理
        assertThat(tenantAtFinish.get()).isEqualTo(TENANT);
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    @Test
    void allValidRowsFinishSuccessWithoutReport() {
        when(fileService.readContent("f-1"))
                .thenReturn(new ByteArrayInputStream(xlsx(
                        new String[] {"M01", "在用"},
                        new String[] {"M02", "停用"})));

        runner.run(TASK_ID);

        verify(repo).finish(eq(TASK_ID), eq(ExchangeTaskStatus.SUCCESS),
                eq(2L), eq(2L), eq(0L), isNull(), any(Instant.class));
        verify(fileService, never()).store(any(InputStream.class), anyString(), anyString());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, times(1)).publishEvent(events.capture());
        assertThat(((ExchangeTaskCompleted) events.getValue()).status()).isEqualTo("SUCCESS");
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    @Test
    void zeroRowsFromMarkRunningExitsAsCanceled() {
        when(repo.markRunning(eq(TASK_ID), any(Instant.class))).thenReturn(0);

        runner.run(TASK_ID);

        verify(fileService, never()).readContent(anyString());
        assertThat(model.batches).isEmpty();
        verify(repo, never()).finish(any(), any(), anyLong(), anyLong(), anyLong(), any(), any());
        verify(publisher, never()).publishEvent(any());
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    @Test
    void cancelObservedBeforeChunkStopsDelivery() {
        // 初始加载可见（RUNNING 快照），首个 chunk 前的取消探针读到 CANCELED → 停止投递
        when(repo.findById(TASK_ID)).thenReturn(
                Optional.of(task(ExchangeTaskStatus.RUNNING)),
                Optional.of(task(ExchangeTaskStatus.CANCELED)));
        when(fileService.readContent("f-1"))
                .thenReturn(new ByteArrayInputStream(xlsx(new String[] {"M01", "在用"})));

        runner.run(TASK_ID);

        assertThat(model.batches).isEmpty();
        verify(repo, never()).bumpProgress(any(), anyLong(), anyLong(), anyLong());
        verify(repo, never()).finish(any(), any(), anyLong(), anyLong(), anyLong(), any(), any());
        verify(publisher, never()).publishEvent(any());
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    @Test
    void sourceReadFailureMarksTaskFailedAndPublishes() {
        when(fileService.readContent("f-1")).thenThrow(new RuntimeException("存储不可达"));

        runner.run(TASK_ID);

        verify(repo).finish(eq(TASK_ID), eq(ExchangeTaskStatus.FAILED),
                eq(0L), eq(0L), eq(0L), contains("存储不可达"), any(Instant.class));
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, times(1)).publishEvent(events.capture());
        assertThat(((ExchangeTaskCompleted) events.getValue()).status()).isEqualTo("FAILED");
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    // ---------------------------------------------------------------- fixtures

    /** 本模块内建 xlsx 字节工厂（照 platform-excel TestSheets 形态：POI 直写一行表头 + 数据行）。 */
    private static byte[] xlsx(String[]... rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Sheet1");
            writeRow(sheet.createRow(0), new String[] {"编码", "状态"});
            for (int r = 0; r < rows.length; r++) {
                writeRow(sheet.createRow(r + 1), rows[r]);
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeRow(org.apache.poi.ss.usermodel.Row row, String[] cells) {
        for (int c = 0; c < cells.length; c++) {
            if (cells[c] != null) {
                row.createCell(c).setCellValue(cells[c]);
            }
        }
    }

    private static ExchangeTaskEntity task(ExchangeTaskStatus status) {
        ExchangeTaskEntity task = new ExchangeTaskEntity(ExchangeTaskType.IMPORT, "m");
        task.setId(TASK_ID);
        task.setTenantId(TENANT);
        task.setStatus(status);
        task.setSourceFileId("f-1");
        return task;
    }

    private static ExchangeFileEntity file(String id, String filename) {
        ExchangeFileEntity file = new ExchangeFileEntity("key-1", filename, XLSX_MIME, 1L);
        file.setId(id);
        return file;
    }
}
