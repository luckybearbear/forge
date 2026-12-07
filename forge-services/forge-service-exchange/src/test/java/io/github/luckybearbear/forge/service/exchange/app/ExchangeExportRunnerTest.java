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
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.fesod.sheet.annotation.ExcelProperty;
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
 * 导出执行器走查：count/分页循环/StreamingSheetWriter 真跑（产物 PK 魔数 + 文件名钦定格式）/
 * 逐页 bump 进度/事件发布/页间隙取消观测停止/取数异常 FAILED。
 */
class ExchangeExportRunnerTest {

    private static final String TASK_ID = "task-e1";
    private static final String TENANT = "t1";
    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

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

    /** 记录型导出模型：fetchPage 依序吐页并记录 (offset, limit)。 */
    static class PagedExportModel implements ExportModel<Row> {
        final List<long[]> fetches = new ArrayList<>();
        private final List<List<Row>> pages;
        private final long total;

        PagedExportModel(List<List<Row>> pages, long total) {
            this.pages = pages;
            this.total = total;
        }

        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("m", "M", Row.class, WriteMode.UPSERT, "code", "m:export");
        }
        @Override public List<Row> fetchPage(long offset, int limit) {
            fetches.add(new long[] {offset, limit});
            int index = (int) (fetches.size() - 1);
            return index < pages.size() ? pages.get(index) : List.of();
        }
        @Override public long count() { return total; }
    }

    static Row row(String code) {
        Row row = new Row();
        row.setCode(code);
        row.setStatus("ENABLED");
        return row;
    }

    ExchangeTaskRepository repo;
    ExchangeFileService fileService;
    ApplicationEventPublisher publisher;
    ExchangeExportRunner runner;
    final AtomicReference<String> tenantAtFinish = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        repo = mock(ExchangeTaskRepository.class);
        fileService = mock(ExchangeFileService.class);
        publisher = mock(ApplicationEventPublisher.class);
        ExchangeProperties properties = new ExchangeProperties();
        properties.setChunkSize(2); // 页大小：首页满页继续、次页短页收尾
        runner = new ExchangeExportRunner(repo, new ExchangeModelRegistry(
                List.of(), List.of(), List.of(new StatusProvider())),
                fileService, properties,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), publisher);
        when(repo.findById(TASK_ID)).thenReturn(Optional.of(task(ExchangeTaskStatus.PENDING)));
        when(repo.markRunning(eq(TASK_ID), any(Instant.class))).thenReturn(1);
        when(repo.finish(any(), any(), anyLong(), anyLong(), anyLong(), any(), any(Instant.class)))
                .thenAnswer(invocation -> {
                    tenantAtFinish.set(TenantContextHolder.getTenantId().orElse(null));
                    return 1;
                });
        when(fileService.store(any(InputStream.class), anyString(), anyString()))
                .thenAnswer(invocation -> file("result-1", invocation.getArgument(1)));
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void pagesThroughModelStoresResultAndFinishes() throws Exception {
        PagedExportModel model = new PagedExportModel(List.of(
                List.of(row("M01"), row("M02")),
                List.of(row("M03"))), 3L);
        runnerRegistry(model);

        runner.run(TASK_ID);

        // 短页（1 < limit 2）即止：两次取数，offset 推进正确
        assertThat(model.fetches).hasSize(2);
        assertThat(model.fetches.get(0)).containsExactly(0L, 2L);
        assertThat(model.fetches.get(1)).containsExactly(2L, 2L);
        // 逐页进度增量
        verify(repo).bumpProgress(TASK_ID, 2L, 2L, 0L);
        verify(repo).bumpProgress(TASK_ID, 1L, 1L, 0L);
        // 产物已 store：文件名钦定格式 + 真 xlsx（PK 魔数，StreamingSheetWriter 真跑）
        ArgumentCaptor<InputStream> result = ArgumentCaptor.forClass(InputStream.class);
        verify(fileService).store(result.capture(), eq("导出_m_" + TASK_ID + ".xlsx"), eq(XLSX_MIME));
        assertThat(result.getValue().readNBytes(2)).containsExactly(0x50, 0x4B);
        // 产物文件已关联任务行
        verify(repo).save(org.mockito.ArgumentMatchers.argThat(
                t -> t instanceof ExchangeTaskEntity
                        && "result-1".equals(((ExchangeTaskEntity) t).getResultFileId())));
        // 终态 + 事件
        verify(repo).finish(eq(TASK_ID), eq(ExchangeTaskStatus.SUCCESS),
                eq(3L), eq(3L), eq(0L), isNull(), any(Instant.class));
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, times(1)).publishEvent(events.capture());
        ExchangeTaskCompleted evt = (ExchangeTaskCompleted) events.getValue();
        assertThat(evt.successRows()).isEqualTo(3);
        assertThat(evt.type()).isEqualTo("EXPORT");
        assertThat(evt.status()).isEqualTo("SUCCESS");
        assertThat(tenantAtFinish.get()).isEqualTo(TENANT);
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    @Test
    void cancelObservedInPageGapStopsWithoutFinish() {
        // 初始加载与首页前探针均可见（RUNNING），首页写完后的页间隙探针读到 CANCELED → 停止
        when(repo.findById(TASK_ID)).thenReturn(
                Optional.of(task(ExchangeTaskStatus.RUNNING)),
                Optional.of(task(ExchangeTaskStatus.RUNNING)),
                Optional.of(task(ExchangeTaskStatus.CANCELED)));
        PagedExportModel model = new PagedExportModel(List.of(
                List.of(row("M01"), row("M02")),
                List.of(row("M03"))), 3L);
        runnerRegistry(model);

        runner.run(TASK_ID);

        assertThat(model.fetches).hasSize(1); // 仅首页（满页写完后进入页间隙即观测到取消）
        verify(repo, times(1)).bumpProgress(TASK_ID, 2L, 2L, 0L);
        verify(fileService, never()).store(any(InputStream.class), anyString(), anyString());
        verify(repo, never()).finish(any(), any(), anyLong(), anyLong(), anyLong(), any(), any());
        verify(publisher, never()).publishEvent(any());
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    @Test
    void fetchFailureMarksTaskFailedAndPublishes() {
        PagedExportModel model = new PagedExportModel(List.of(List.of(row("M01"), row("M02"))), 2L) {
            @Override public List<Row> fetchPage(long offset, int limit) {
                throw new RuntimeException("数据库连接中断");
            }
        };
        runnerRegistry(model);

        runner.run(TASK_ID);

        verify(repo).finish(eq(TASK_ID), eq(ExchangeTaskStatus.FAILED),
                eq(0L), eq(0L), eq(0L), contains("数据库连接中断"), any(Instant.class));
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, times(1)).publishEvent(events.capture());
        assertThat(((ExchangeTaskCompleted) events.getValue()).status()).isEqualTo("FAILED");
        assertThat(TenantContextHolder.getTenantId()).isEmpty();
    }

    // ---------------------------------------------------------------- fixtures

    /** 以给定模型重建 runner（注册表在构造期固化模型索引）。 */
    private void runnerRegistry(ExportModel<Row> model) {
        runner = new ExchangeExportRunner(repo,
                new ExchangeModelRegistry(List.of(), List.of(model), List.of(new StatusProvider())),
                fileService, propertiesWithChunk2(),
                new TransactionTemplate(mock(PlatformTransactionManager.class)), publisher);
    }

    private static ExchangeProperties propertiesWithChunk2() {
        ExchangeProperties properties = new ExchangeProperties();
        properties.setChunkSize(2);
        return properties;
    }

    private static ExchangeTaskEntity task(ExchangeTaskStatus status) {
        ExchangeTaskEntity task = new ExchangeTaskEntity(ExchangeTaskType.EXPORT, "m");
        task.setId(TASK_ID);
        task.setTenantId(TENANT);
        task.setStatus(status);
        return task;
    }

    private static ExchangeFileEntity file(String id, String filename) {
        ExchangeFileEntity file = new ExchangeFileEntity("key-e1", filename, XLSX_MIME, 1L);
        file.setId(id);
        return file;
    }
}
