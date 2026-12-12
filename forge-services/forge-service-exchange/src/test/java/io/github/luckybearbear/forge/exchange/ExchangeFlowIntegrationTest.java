package io.github.luckybearbear.forge.exchange;

import io.github.luckybearbear.forge.contract.exchange.ExchangeTaskCompleted;
import io.github.luckybearbear.forge.platform.excel.ColumnOption;
import io.github.luckybearbear.forge.platform.excel.ColumnSelectProvider;
import io.github.luckybearbear.forge.platform.excel.ExchangeColumn;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheet;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import io.github.luckybearbear.forge.platform.security.CurrentUser;
import io.github.luckybearbear.forge.platform.security.CurrentUserProvider;
import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.platform.security.auth.ForgeAuthentication;
import io.github.luckybearbear.forge.platform.security.token.StoredToken;
import io.github.luckybearbear.forge.platform.security.token.TokenGrant;
import io.github.luckybearbear.forge.platform.test.AbstractIntegrationTest;
import io.github.luckybearbear.forge.platform.test.TenantTestSupport;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeFileService;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeModelRegistry;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeProperties;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeTaskService;
import io.github.luckybearbear.forge.service.exchange.app.TaskExecutor;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * service-exchange 全链路集成测试（真实 PG 容器 + local 存储 + 虚拟线程执行器——本特性第一次
 * 真容器验证）：8 端点 MockMvc（/app-api 双端前缀经 forge-spring-boot-starter 的
 * WebMvcRegistrations 生效）+ service 直调两路。核心验证目标（T14 评审注入）：
 *
 * <ul>
 * <li><b>真库叠加行为</b>：@TenantId 判别式 + @Modifying 状态机迁移 + REQUIRES_NEW 批事务 +
 *     TransactionTemplate 短事务——T11-T14 的离线翻译/Mockito 证据链在此兑现。</li>
 * <li><b>事件断言语义</b>：ExchangeTaskCompleted 仅 completed/failed/partial 发布——CANCELED
 *     不发布、finish 0 行（并发终态）不发布。</li>
 * <li><b>T14 三补路径</b>：INSERT_ONLY 不调 loadExisting、导出 count=-1 退化、maxRows 超限拒斥。</li>
 * </ul>
 *
 * <p><b>包位置在服务根包之外</b>（...forge.exchange，org/identity 集成测试同范式，裁定③）：
 * 测试源集自备 @SpringBootApplication 引导只扫本包，服务 bean 全走本模块 jar 的
 * {@code AutoConfiguration.imports} 自动配置路径（与消费应用同路）——<b>不用 @Import</b>：
 * exchange 的 JPA 仓库启用收在 {@code @ConditionalOnBean(EntityManagerFactory)} 嵌套配置
 * （T10 守卫），@Import 旁路自动配置排序（after=HibernateJpaAutoConfiguration）令守卫
 * 在 EMF 注册前评估恒假、仓库不注册；identity/organization 的无守卫样板无此差异。
 * TestApp 若栖身服务根包会被 {@code ExchangeServiceAutoConfigurationTest} 的 runner 扫描拾取
 * （组件扫描交叉泄漏，organization Task 4 实证）。MockMvc addFilters=false：服务模块测试
 * 不引整套 security（@PreAuthorize 方法安全由消费端激活），权限双查经 ForgeAuthentication
 * （TokenAuthFilter 同构）填充 SecurityContextHolder 驱动服务层校验器。
 *
 * <p>chunk-size=2：3 行导入跨两 chunk（bump 增量多批真库累加）+ 导出分页循环多页驱动；
 * executor 同步等待用 Awaitility 轮询任务行至终态。
 */
@SpringBootTest(classes = ExchangeFlowIntegrationTest.TestApp.class, properties = {
        "forge.storage.type=local",
        "forge.exchange.max-concurrent-tasks=2",
        "forge.exchange.chunk-size=2"})
@AutoConfigureMockMvc(addFilters = false)
class ExchangeFlowIntegrationTest extends AbstractIntegrationTest {

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String USER_TYPE_MEMBER = "MEMBER";

    /** 测试装配：4 个 SPI 模型 bean（"it" 双侧 / "ins" INSERT_ONLY 导入 / "paged" count=-1 导出）+ 下拉提供者 + 事件记录器。 */
    @SpringBootApplication
    static class TestApp {

        @Bean
        ItImportModel itImportModel() {
            return new ItImportModel();
        }

        @Bean
        ItExportModel itExportModel() {
            return new ItExportModel();
        }

        @Bean
        InsertOnlyImportModel insertOnlyImportModel() {
            return new InsertOnlyImportModel();
        }

        @Bean
        PagedExportModel pagedExportModel() {
            return new PagedExportModel();
        }

        @Bean
        ItStatusProvider itStatusProvider() {
            return new ItStatusProvider();
        }

        @Bean
        EventRecorder eventRecorder() {
            return new EventRecorder();
        }

        /**
         * 审计用户桥（TokenAuthFilter 同构语义）：生产装配由 security 链把认证结果填入
         * CurrentUserProvider（JPA 审计 createdBy = userId），与 ExchangeTaskService 的
         * SecurityContextHolder 取名一致——防重查询 (tenant, createdBy) 两路同源。本上下文
         * 无 security 链（服务模块测试不引整套 security），经 SecurityContextHolder 直桥
         * 复现同一不变式（缺席时审计回退 "system"，防重面失配）。
         */
        @Bean
        CurrentUserProvider currentUserProvider() {
            return () -> Optional.ofNullable(SecurityContextHolder.getContext().getAuthentication())
                    .map(auth -> new CurrentUser(auth.getName(), auth.getName()));
        }
    }

    /** 样例行 POJO（public：fesod newInstance 反射绑定，T4 裁定）；行错误经非法标签单通道产生。 */
    @ExchangeSheet(key = "it", name = "IT件")
    public static class ItRow {
        @ExcelProperty("编码")
        private String code;
        @ExchangeColumn(optionsProvider = "it-status")
        @ExcelProperty("状态")
        private String status;

        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }

    static class ItStatusProvider implements ColumnSelectProvider {
        @Override public String getName() { return "it-status"; }
        @Override public List<ColumnOption> getOptions() {
            return List.of(new ColumnOption("在用", "ENABLED"), new ColumnOption("停用", "DISABLED"));
        }
    }

    /** UPSERT 导入模型：loadExisting 键集与 saveBatch 批次均记录（worker/测试双线程写读）。 */
    static class ItImportModel implements ImportModel<ItRow> {
        final List<String> keys = new CopyOnWriteArrayList<>();
        final List<List<ItRow>> batches = new CopyOnWriteArrayList<>();

        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("it", "IT件", ItRow.class, WriteMode.UPSERT, "code", "it:import");
        }

        @Override public Map<String, ItRow> loadExisting(Collection<String> businessKeys) {
            keys.addAll(businessKeys);
            return Map.of();
        }

        @Override public void saveBatch(List<ItRow> rows) {
            batches.add(List.copyOf(rows));
        }
    }

    /** count 已知（=DATA 5 行）导出模型：fetchPage 偏移记录可断言。 */
    static class ItExportModel implements ExportModel<ItRow> {
        final List<Long> offsets = new CopyOnWriteArrayList<>();

        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("it", "IT件", ItRow.class, WriteMode.UPSERT, "code", "it:export");
        }

        @Override public List<ItRow> fetchPage(long offset, int limit) {
            offsets.add(offset);
            return DATA.subList((int) Math.min(offset, DATA.size()),
                    (int) Math.min(offset + limit, DATA.size()));
        }

        @Override public long count() { return DATA.size(); }
    }

    /** count=-1（缺省未知）导出模型：进度退化为已写行数，靠短页/空页终止。 */
    static class PagedExportModel implements ExportModel<ItRow> {
        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("paged", "分页导出", ItRow.class, WriteMode.UPSERT, "code", "paged:export");
        }

        @Override public List<ItRow> fetchPage(long offset, int limit) {
            return DATA.subList((int) Math.min(offset, DATA.size()),
                    (int) Math.min(offset + limit, DATA.size()));
        }
    }

    /** INSERT_ONLY 导入模型：loadExisting 调用计数（断言恒 0——执行器按 writeMode 跳过前置查询）。 */
    static class InsertOnlyImportModel implements ImportModel<ItRow> {
        final AtomicInteger loadExistingCalls = new AtomicInteger();
        final List<List<ItRow>> batches = new CopyOnWriteArrayList<>();

        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("ins", "纯导入件", ItRow.class, WriteMode.INSERT_ONLY, "code", "ins:import");
        }

        @Override public Map<String, ItRow> loadExisting(Collection<String> businessKeys) {
            loadExistingCalls.incrementAndGet();
            return Map.of();
        }

        @Override public void saveBatch(List<ItRow> rows) {
            batches.add(List.copyOf(rows));
        }
    }

    /** 契约事件记录器（同步 @EventListener，org/identity 范式）。 */
    static class EventRecorder {

        final List<ExchangeTaskCompleted> events = new CopyOnWriteArrayList<>();

        @EventListener
        void on(ExchangeTaskCompleted event) {
            events.add(event);
        }

        List<ExchangeTaskCompleted> byTaskId(String taskId) {
            return events.stream().filter(e -> e.taskId().equals(taskId)).toList();
        }
    }

    private static final List<ItRow> DATA =
            List.of(row("M01"), row("M02"), row("M03"), row("M04"), row("M05"));

    private static ItRow row(String code) {
        ItRow row = new ItRow();
        row.setCode(code);
        row.setStatus("ENABLED");
        return row;
    }

    @Autowired MockMvc mockMvc;
    @Autowired ExchangeTaskService tasks;
    @Autowired ExchangeModelRegistry registry;
    @Autowired TaskExecutor executor;
    @Autowired ExchangeFileService files;
    @Autowired ExchangeProperties properties;
    @Autowired ItImportModel itImport;
    @Autowired ItExportModel itExport;
    @Autowired InsertOnlyImportModel insertOnly;
    @Autowired EventRecorder recorder;

    // ---------------------------------------------------------------- 1. 导入全链路（HTTP + 报告下载 + 事件）

    @Test
    void httpImportPartialSuccessWithReportDownloadAndEvent() throws Exception {
        String tenant = "t-it-import";
        String user = "u-it-import";
        Set<String> authorities = Set.of("exchange:task:view", "exchange:import", "it:import");

        ResultActions response = asUser(tenant, user, authorities,
                multipart("/app-api/exchange/imports")
                        .file(new MockMultipartFile("file", "in.xlsx", XLSX_MIME, xlsx(
                                new String[] {"M01", "在用"},
                                new String[] {"M02", "停用"},
                                new String[] {"M03", "随便写"})))
                        .param("modelKey", "it"));
        response.andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.type").value("IMPORT"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.modelKey").value("it"));
        String taskId = extractId(response);

        ExchangeTaskEntity done = awaitTerminal(tenant, taskId);
        assertThat(done.getStatus()).isEqualTo(ExchangeTaskStatus.PARTIAL_SUCCESS);
        assertThat(done.getProcessedRows()).isEqualTo(3);
        assertThat(done.getSuccessRows()).isEqualTo(2);
        assertThat(done.getErrorRows()).isEqualTo(1);
        assertThat(done.getErrorReportFileId()).isNotNull();
        assertThat(done.getResultFileId()).isNull();
        assertThat(done.getErrorMessage()).isNull();
        assertThat(done.getStartedAt()).isNotNull();
        assertThat(done.getFinishedAt()).isNotNull();

        // UPSERT 前置查询真库验证：合法行键集送达（chunk1=M01/M02，chunk2 全非法无批）；标签已回写
        assertThat(itImport.keys).containsExactly("M01", "M02");
        assertThat(itImport.batches).hasSize(1);
        assertThat(itImport.batches.getFirst()).hasSize(2);
        assertThat(itImport.batches.getFirst().get(0).getStatus()).isEqualTo("ENABLED");
        assertThat(itImport.batches.getFirst().get(1).getStatus()).isEqualTo("DISABLED");

        // 错误报告下载：流式 + 回读 exchange_file 行的 content-type + disposition；PK 魔数
        byte[] report = asUser(tenant, user, authorities,
                        get("/app-api/exchange/tasks/" + taskId + "/files/" + done.getErrorReportFileId()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString(XLSX_MIME)))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(report[0]).isEqualTo((byte) 0x50);
        assertThat(report[1]).isEqualTo((byte) 0x4B);

        // 事件断言语义：partial 发布（成功 2 / 错误 1 / 租户与终态名回填）
        assertThat(recorder.byTaskId(taskId)).hasSize(1);
        ExchangeTaskCompleted event = recorder.byTaskId(taskId).getFirst();
        assertThat(event.tenantId()).isEqualTo(tenant);
        assertThat(event.type()).isEqualTo("IMPORT");
        assertThat(event.modelKey()).isEqualTo("it");
        assertThat(event.status()).isEqualTo("PARTIAL_SUCCESS");
        assertThat(event.successRows()).isEqualTo(2);
        assertThat(event.errorRows()).isEqualTo(1);
        assertThat(event.occurredAt()).isNotNull();

        // 文件归属校验：与任务无关联的文件 id / 未知 id → 404（EXCH-0404）
        String strayFileId = asUserResult(tenant, user, authorities,
                () -> files.store(new ByteArrayInputStream(xlsx(new String[] {"X", "在用"})),
                        "stray.xlsx", XLSX_MIME).getId());
        asUser(tenant, user, authorities,
                get("/app-api/exchange/tasks/" + taskId + "/files/" + strayFileId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EXCH-0404"));
        asUser(tenant, user, authorities,
                get("/app-api/exchange/tasks/" + taskId + "/files/no-such-file"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EXCH-0404"));
    }

    // ---------------------------------------------------------------- 2. 上传入口守卫（magic number 白名单）

    @Test
    void importRejectsNonExcelMagicNumberWithExch415() throws Exception {
        String tenant = "t-it-magic";
        String user = "u-it-magic";
        Set<String> authorities = Set.of("exchange:task:view", "exchange:import", "it:import");

        asUser(tenant, user, authorities,
                multipart("/app-api/exchange/imports")
                        .file(new MockMultipartFile("file", "evil.csv", "text/csv",
                                "not an excel".getBytes()))
                        .param("modelKey", "it"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("EXCH-0415"));

        // 白名单内魔数但模型未注册：EXCH-0400（注册表解析在建任务时拒绝）
        asUser(tenant, user, authorities,
                multipart("/app-api/exchange/imports")
                        .file(new MockMultipartFile("file", "ok.xlsx", XLSX_MIME,
                                xlsx(new String[] {"M01", "在用"})))
                        .param("modelKey", "no-such-model"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXCH-0400"));
    }

    @Test
    void importRejectsMacroContainerAndAcceptsCaseInsensitiveSuffix() throws Exception {
        String tenant = "t-it-macro";
        String user = "u-it-macro";
        Set<String> authorities = Set.of("exchange:task:view", "exchange:import", "it:import");

        // .xlsm 宏容器：zip 魔数合法但扩展名不在白名单——宏拒绝（spec §9，终审 F1）
        asUser(tenant, user, authorities,
                multipart("/app-api/exchange/imports")
                        .file(new MockMultipartFile("file", "macro.xlsm", XLSX_MIME,
                                xlsx(new String[] {"M01", "在用"})))
                        .param("modelKey", "it"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("EXCH-0415"));

        // 扩展名白名单大小写不敏感：.XLSX 合法放行至模型解析（未注册 → EXCH-0400）
        asUser(tenant, user, authorities,
                multipart("/app-api/exchange/imports")
                        .file(new MockMultipartFile("file", "UPPER.XLSX", XLSX_MIME,
                                xlsx(new String[] {"M01", "在用"})))
                        .param("modelKey", "no-such-model"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXCH-0400"));
    }

    // ---------------------------------------------------------------- 3. models/template 端点

    @Test
    void modelsListAndTemplateDownloadEndpoints() throws Exception {
        String tenant = "t-it-models";
        String user = "u-it-models";
        Set<String> authorities = Set.of("exchange:task:view", "exchange:import", "it:import");

        asUser(tenant, user, authorities, get("/app-api/exchange/models"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data[?(@.key=='it' && @.type=='IMPORT')]").exists())
                .andExpect(jsonPath("$.data[?(@.key=='it' && @.type=='EXPORT')]").exists())
                .andExpect(jsonPath("$.data[?(@.key=='ins')]").exists())
                .andExpect(jsonPath("$.data[?(@.key=='paged')]").exists());

        byte[] template = asUser(tenant, user, authorities,
                        get("/app-api/exchange/models/it/template"))
                .andExpect(status().isOk())
                // Spring ContentDisposition 双段输出：ASCII 回退 filename= + RFC 5987 filename*=UTF-8''
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        containsString("filename*=UTF-8''%E6%A8%A1%E6%9D%BF")))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString(XLSX_MIME)))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(template[0]).isEqualTo((byte) 0x50); // 模板即时生成不落存储：真 xlsx 字节
        assertThat(template[1]).isEqualTo((byte) 0x4B);

        // 未注册 key → EXCH-0400
        asUser(tenant, user, authorities, get("/app-api/exchange/models/no-such/template"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXCH-0400"));
    }

    // ---------------------------------------------------------------- 4. 导出全链路（count 已知 + 产物下载 + 事件）

    @Test
    void httpExportWithExactCountDownloadsResultAndPublishes() throws Exception {
        String tenant = "t-it-export";
        String user = "u-it-export";
        Set<String> authorities = Set.of("exchange:task:view", "exchange:export", "it:export", "paged:export");

        // 契约校验：空白 modelKey → 400（@NotBlank）
        asUser(tenant, user, authorities,
                post("/app-api/exchange/exports").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelKey\":\" \"}"))
                .andExpect(status().isBadRequest());

        ResultActions response = asUser(tenant, user, authorities,
                post("/app-api/exchange/exports").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelKey\":\"it\"}"));
        response.andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.type").value("EXPORT"))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        String taskId = extractId(response);

        ExchangeTaskEntity done = awaitTerminal(tenant, taskId);
        assertThat(done.getStatus()).isEqualTo(ExchangeTaskStatus.SUCCESS);
        assertThat(done.getProcessedRows()).isEqualTo(5);
        assertThat(done.getSuccessRows()).isEqualTo(5);
        assertThat(done.getErrorRows()).isZero();
        assertThat(done.getResultFileId()).isNotNull();
        assertThat(done.getErrorMessage()).isNull();

        // count>=0 写满即止：chunk-size=2 → 偏移 0/2/4（第三页 1 行写满 total=5 提前终止，无空页轮询）
        assertThat(itExport.offsets).containsExactly(0L, 2L, 4L);

        // 详情端点视图 + 产物下载（PK 魔数 + disposition）
        asUser(tenant, user, authorities, get("/app-api/exchange/tasks/" + taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(taskId))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.resultFileId").isNotEmpty());
        byte[] result = asUser(tenant, user, authorities,
                        get("/app-api/exchange/tasks/" + taskId + "/files/" + done.getResultFileId()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(result[0]).isEqualTo((byte) 0x50);
        assertThat(result[1]).isEqualTo((byte) 0x4B);

        assertThat(recorder.byTaskId(taskId)).hasSize(1);
        assertThat(recorder.byTaskId(taskId).getFirst().status()).isEqualTo("SUCCESS");
        assertThat(recorder.byTaskId(taskId).getFirst().successRows()).isEqualTo(5);
        assertThat(recorder.byTaskId(taskId).getFirst().type()).isEqualTo("EXPORT");
    }

    // ---------------------------------------------------------------- 5. T14 补路径：导出 count=-1 退化

    @Test
    void exportCountUnknownDegradesProgressToWrittenRows() throws Exception {
        String tenant = "t-it-paged";
        String user = "u-it-paged";

        ResultActions response = asUser(tenant, user,
                Set.of("exchange:task:view", "exchange:export", "paged:export"),
                post("/app-api/exchange/exports").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelKey\":\"paged\"}"));
        response.andExpect(status().isOk());
        String taskId = extractId(response);

        // count=-1：进度退化为已写行数（5 = 2+2+1 短页终止）
        ExchangeTaskEntity done = awaitTerminal(tenant, taskId);
        assertThat(done.getStatus()).isEqualTo(ExchangeTaskStatus.SUCCESS);
        assertThat(done.getProcessedRows()).isEqualTo(5);
        assertThat(done.getSuccessRows()).isEqualTo(5);
        assertThat(done.getResultFileId()).isNotNull();
        assertThat(recorder.byTaskId(taskId)).hasSize(1);
        assertThat(recorder.byTaskId(taskId).getFirst().status()).isEqualTo("SUCCESS");
    }

    // ---------------------------------------------------------------- 6. T14 补路径：INSERT_ONLY 不调 loadExisting

    @Test
    void insertOnlyImportSkipsLoadExisting() {
        String tenant = "t-it-ins";
        String taskId = asUserResult(tenant, "u-it-ins", Set.of("exchange:import", "ins:import"), () -> {
            String fileId = files.store(
                    new ByteArrayInputStream(xlsx(new String[] {"M01", "在用"}, new String[] {"M02", "停用"})),
                    "ins.xlsx", XLSX_MIME).getId();
            ExchangeTaskEntity task = tasks.createImport("ins", fileId);
            executor.submit(task);
            return task.getId();
        });

        ExchangeTaskEntity done = awaitTerminal(tenant, taskId);
        assertThat(done.getStatus()).isEqualTo(ExchangeTaskStatus.SUCCESS);
        assertThat(done.getSuccessRows()).isEqualTo(2);
        assertThat(insertOnly.loadExistingCalls.get()).isZero(); // writeMode=INSERT_ONLY：前置查询被跳过
        assertThat(insertOnly.batches).hasSize(1);
        assertThat(insertOnly.batches.getFirst()).hasSize(2);
        assertThat(recorder.byTaskId(taskId)).hasSize(1);
        assertThat(recorder.byTaskId(taskId).getFirst().status()).isEqualTo("SUCCESS");
    }

    // ---------------------------------------------------------------- 7. T14 补路径：maxRows 超限拒斥

    @Test
    void importRowsBeyondMaxRowsFailsTask() {
        String tenant = "t-it-max";
        long originalMaxRows = properties.getMaxRows();
        properties.setMaxRows(2); // 3 数据行超限 → 解析期 RowLimitExceeded → FAILED
        try {
            String taskId = asUserResult(tenant, "u-it-max", Set.of("exchange:import", "it:import"), () -> {
                String fileId = files.store(
                        new ByteArrayInputStream(xlsx(new String[] {"M01", "在用"},
                                new String[] {"M02", "停用"}, new String[] {"M03", "在用"})),
                        "over.xlsx", XLSX_MIME).getId();
                ExchangeTaskEntity task = tasks.createImport("it", fileId);
                executor.submit(task);
                return task.getId();
            });

            ExchangeTaskEntity done = awaitTerminal(tenant, taskId);
            assertThat(done.getStatus()).isEqualTo(ExchangeTaskStatus.FAILED);
            assertThat(done.getErrorMessage()).contains("上限");
            assertThat(done.getSuccessRows()).isZero();
            // failed 终态照契约发布（completed/failed/partial 三态之一）
            assertThat(recorder.byTaskId(taskId)).hasSize(1);
            assertThat(recorder.byTaskId(taskId).getFirst().status()).isEqualTo("FAILED");
        } finally {
            properties.setMaxRows(originalMaxRows);
        }
    }

    // ---------------------------------------------------------------- 8. 取消语义：CANCELED 不发布 + 状态机守卫

    @Test
    void canceledTaskPublishesNoEventAndRejectsDoubleCancel() throws Exception {
        String tenant = "t-it-cancel";
        String user = "u-it-cancel";
        Set<String> authorities = Set.of("exchange:task:view", "exchange:export", "it:export");

        // PENDING 建任务（不投执行器）→ HTTP 取消 → CANCELED
        String taskId = asUserResult(tenant, user, authorities, () -> tasks.createExport("it").getId());
        asUser(tenant, user, authorities, put("/app-api/exchange/tasks/" + taskId + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));

        // 已终态再取消：EXCH-0409
        asUser(tenant, user, authorities, put("/app-api/exchange/tasks/" + taskId + "/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXCH-0409"));

        // 取消后投执行器：markRunning 0 行静默退出——无终态迁移、无事件（finish 0 行不发布）
        asUserResult(tenant, user, authorities, () -> {
            executor.submit(tasks.get(taskId));
            return null;
        });
        await().pollDelay(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2))
                .until(() -> TenantTestSupport.runAsResult(tenant,
                        () -> tasks.get(taskId).getStatus()) == ExchangeTaskStatus.CANCELED);
        assertThat(recorder.byTaskId(taskId)).isEmpty(); // CANCELED 不发布（事件归属取消方语义）

        // 分页端点过滤：status=CANCELED 含本任务；未知任务详情 404
        asUser(tenant, user, authorities,
                get("/app-api/exchange/tasks").param("type", "EXPORT").param("status", "CANCELED")
                        .param("page", "0").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id=='" + taskId + "')]").exists());
        asUser(tenant, user, authorities, get("/app-api/exchange/tasks/no-such-task"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EXCH-0404"));
    }

    // ---------------------------------------------------------------- 9. 防重复提交（同人同模型活动任务）

    @Test
    void duplicateActiveTaskRejectedWithExch409() throws Exception {
        String tenant = "t-it-dup";
        String user = "u-it-dup";
        Set<String> authorities = Set.of("exchange:import", "it:import");

        // 已有活动任务（PENDING，未投递）→ 同人同模型再建 → EXCH-0409
        asUserResult(tenant, user, authorities, () -> tasks.createImport("it", null));
        asUser(tenant, user, authorities,
                multipart("/app-api/exchange/imports")
                        .file(new MockMultipartFile("file", "dup.xlsx", XLSX_MIME,
                                xlsx(new String[] {"M01", "在用"})))
                        .param("modelKey", "it"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXCH-0409"));
    }

    // ---------------------------------------------------------------- helpers

    /** 请求线程填充 ForgeAuthentication（TokenAuthFilter 同构）+ 租户 TTL——MockMvc 同线程执行。 */
    private ResultActions asUser(String tenantId, String userId, Set<String> authorities,
            RequestBuilder request) throws Exception {
        authenticate(tenantId, userId, authorities);
        try {
            return mockMvc.perform(request);
        } finally {
            SecurityContextHolder.clearContext();
            TenantContextHolder.clear();
        }
    }

    private <T> T asUserResult(String tenantId, String userId, Set<String> authorities, Supplier<T> action) {
        authenticate(tenantId, userId, authorities);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
            TenantContextHolder.clear();
        }
    }

    private void authenticate(String tenantId, String userId, Set<String> authorities) {
        TenantContextHolder.setTenantId(tenantId);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(ForgeAuthentication.of(
                new StoredToken("raw-" + userId,
                        new TokenGrant(userId, tenantId, USER_TYPE_MEMBER, authorities),
                        Instant.now().plus(Duration.ofMinutes(5))),
                "raw-" + userId));
        SecurityContextHolder.setContext(context);
    }

    /** executor 同步等待：Awaitility 轮询任务行至终态（判别式需在任务租户上下文内读）。 */
    private ExchangeTaskEntity awaitTerminal(String tenantId, String taskId) {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100))
                .until(() -> TenantTestSupport.runAsResult(tenantId, () -> tasks.get(taskId).getStatus())
                        .name().matches("SUCCESS|PARTIAL_SUCCESS|FAILED|CANCELED"));
        return TenantTestSupport.runAsResult(tenantId, () -> tasks.get(taskId));
    }

    private static String extractId(ResultActions response) throws Exception {
        return response.andReturn().getResponse().getContentAsString()
                .replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }

    /** xlsx 字节工厂（T14 单测同款：POI 直写一行表头 + 数据行）；包内共享——admin 面集成测试
     * （ExchangeAdminApiIntegrationTest）复用单源，不复制夹具。 */
    static byte[] xlsx(String[]... rows) {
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
}
