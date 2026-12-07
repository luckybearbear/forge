package io.github.luckybearbear.forge.demo;

import com.jayway.jsonpath.JsonPath;
import io.github.luckybearbear.forge.platform.test.AbstractIntegrationTest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 17 引入引出全链路冒烟（真实 HTTP 链 + Testcontainers PG/Redis/local 存储）：demo 首次
 * 以<b>真实认证 token</b> 走完 模板下载 → multipart 导入（mold 模型，1 合法行 + 1 错误行）→
 * Awaitility 轮询 PARTIAL_SUCCESS → 错误报告下载（PK 魔数）——与 forge-service-exchange 的
 * {@code ExchangeFlowIntegrationTest}（服务级 8 端点，测试内造 TokenGrant）互补，本测试钉的是
 * <b>装配正确性</b>：demo 上下文里 exchange 自动配置（执行器/注册表/存储）+ mold SPI bean +
 * 权限种子（V202611191100 exchange 码 + V202611191210 mold 码经 Flyway 合并执行，ADMIN 字典
 * 全量差集机制自动含新码——T16 链路的端到端兑现）+ 双端前缀 /app-api。
 *
 * <p><b>401/403 断言</b>（brief 钦定 + 易构造的 403 一并）：未带 token POST → 401 FORGE-0401；
 * mold-viewer（VIEWER 仅 mold:read，缺 exchange:task:view/exchange:import）POST → 403
 * FORGE-0403——类级门禁先拦（模型级双查的 403 路径在服务级集成测试覆盖，demo 侧不重复）。
 */
@SpringBootTest(classes = ForgeDemoApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
// 上下文生命周期对齐容器生命周期（T17 实证修复）：本类与 DemoFlowIntegrationTest 的
// Spring 上下文 cache key 完全相同（同 classes+profile，DemoAuthFlow 因 ProbeConfig 独特），
// 而 AbstractIntegrationTest 的类级 @Container 在先跑类结束时销毁——后跑类（字母序本类
// 之后是 DemoFlow）复用缓存上下文即连已停容器（Hikari 死连接 → login 500 / health 503，
// 全量 verify 下确定性复现）。@DirtiesContext 令本类结束即弃上下文，后续同类重键测试
// 自建上下文+新容器。
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DemoExchangeFlowIntegrationTest extends AbstractIntegrationTest {

    private static final Duration AWAIT = Duration.ofSeconds(15);
    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @LocalServerPort
    int port;

    // Boot 4 无 TestRestTemplate：直连 RestTemplate + 直通错误处理器（demo 既有范式）
    RestTemplate rest = noThrowRestTemplate();

    // ---- 401：未带 token 的导入请求被安全链入口拒绝 ----

    /**
     * 未带 token 的导入请求 → 401（钦定场景，POST 侧断言状态码）。注：401 由 TokenAuthFilter
     * 在<b>请求体被消费前</b>写出（403 则在方法安全层、请求体已被消费）——multipart 大请求体
     * 场景实测连接被服务端提前收尾，JDK HttpURLConnection 表现为响应头带
     * Content-Length 但 body 读到 null（DemoAuthFlow 场景 1 的 GET 无请求体则体完好）——故
     * FORGE-0401 JSON 体断言用无请求体的模板 GET（同一 401 时序，稳定可断言）。
     */
    @Test
    void anonymousImportIsRejectedWith401() {
        ResponseEntity<String> response = rest.postForEntity(url("/app-api/exchange/imports"),
                multipart(null, xlsx(new String[] {"M01", "冒烟", "两腔", "在用"}), "mold"), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(401);

        ResponseEntity<String> template = rest.getForEntity(
                url("/app-api/exchange/models/mold/template"), String.class);
        assertThat(template.getStatusCode().value()).isEqualTo(401);
        assertThat((String) JsonPath.read(template.getBody(), "$.code")).isEqualTo("FORGE-0401");
    }

    // ---- 403：mold-viewer（仅 mold:read）缺 exchange 功能级权限 ----

    @Test
    void viewerWithoutExchangeAuthorityGets403() {
        String viewerToken = login("t-mold", "mold-viewer", "Viewer@123");
        ResponseEntity<String> response = rest.postForEntity(url("/app-api/exchange/imports"),
                multipart(viewerToken, xlsx(new String[] {"M01", "冒烟", "两腔", "在用"}), "mold"),
                String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat((String) JsonPath.read(response.getBody(), "$.code")).isEqualTo("FORGE-0403");
    }

    // ---- 主链路：登录 → 模板 → 导入（1 错误行）→ 轮询 PARTIAL_SUCCESS → 错误报告 ----

    @Test
    void fullExchangeFlowReachesPartialSuccessAndServesErrorReport() {
        String token = login("t-mfg", "mfg-admin", "Admin@123");

        // 模板下载：mold 模型即时生成（样式 + 状态下拉），PK 魔数 + xlsx content-type
        ResponseEntity<byte[]> template = rest.exchange(url("/app-api/exchange/models/mold/template"),
                HttpMethod.GET, bearerBytes(token), byte[].class);
        assertThat(template.getStatusCode().value()).isEqualTo(200);
        assertThat(template.getHeaders().getContentType()).isNotNull();
        assertThat(template.getHeaders().getContentType().toString()).contains("spreadsheetml");
        assertThat(template.getBody()).isNotNull();
        assertThat(template.getBody()[0]).isEqualTo((byte) 0x50);
        assertThat(template.getBody()[1]).isEqualTo((byte) 0x4B);

        // 导入：第二行名称空白 → @NotBlank 行错误（错误行进报告，不阻断合法行 UPSERT 入库）
        String marker = String.valueOf(System.nanoTime());
        ResponseEntity<String> imported = rest.postForEntity(url("/app-api/exchange/imports"),
                multipart(token, xlsx(
                        new String[] {"M-OK-" + marker, "冒烟模具", "两腔", "在用"},
                        new String[] {"M-ERR-" + marker, "", "一腔", "在用"}), "mold"), String.class);
        assertThat(imported.getStatusCode().value()).as("import: %s", imported.getBody()).isEqualTo(200);
        assertThat((String) JsonPath.read(imported.getBody(), "$.code")).isEqualTo("OK");
        assertThat((String) JsonPath.read(imported.getBody(), "$.data.type")).isEqualTo("IMPORT");
        assertThat((String) JsonPath.read(imported.getBody(), "$.data.status")).isEqualTo("PENDING");
        String taskId = JsonPath.read(imported.getBody(), "$.data.id");

        // 轮询任务详情至 PARTIAL_SUCCESS（虚拟线程异步执行，真实 HTTP 轮询即前端/README 姿势）
        Awaitility.await().atMost(AWAIT).untilAsserted(() -> {
            ResponseEntity<String> task = rest.exchange(url("/app-api/exchange/tasks/" + taskId),
                    HttpMethod.GET, bearer(token), String.class);
            assertThat(task.getStatusCode().value()).isEqualTo(200);
            assertThat((String) JsonPath.read(task.getBody(), "$.data.status"))
                    .isEqualTo("PARTIAL_SUCCESS");
        });
        ResponseEntity<String> done = rest.exchange(url("/app-api/exchange/tasks/" + taskId),
                HttpMethod.GET, bearer(token), String.class);
        // 行计数 long 经 web-starter 的 JacksonLongToStringModule 序列化为字符串（防 JS 精度丢失）
        assertThat((String) JsonPath.read(done.getBody(), "$.data.successRows")).isEqualTo("1");
        assertThat((String) JsonPath.read(done.getBody(), "$.data.errorRows")).isEqualTo("1");
        String errorReportFileId = JsonPath.read(done.getBody(), "$.data.errorReportFileId");
        assertThat(errorReportFileId).isNotBlank();

        // 错误报告下载：PK 魔数 + attachment + xlsx content-type（回读 exchange_file 元数据行）
        ResponseEntity<byte[]> report = rest.exchange(
                url("/app-api/exchange/tasks/" + taskId + "/files/" + errorReportFileId),
                HttpMethod.GET, bearerBytes(token), byte[].class);
        assertThat(report.getStatusCode().value()).isEqualTo(200);
        assertThat(report.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment");
        assertThat(report.getHeaders().getContentType().toString()).contains("spreadsheetml");
        assertThat(report.getBody()).isNotNull();
        assertThat(report.getBody()[0]).isEqualTo((byte) 0x50);
        assertThat(report.getBody()[1]).isEqualTo((byte) 0x4B);

        // 模型列表收口：mold 双侧（IMPORT/EXPORT）经注册表对当前租户可见
        ResponseEntity<String> models = rest.exchange(url("/app-api/exchange/models"),
                HttpMethod.GET, bearer(token), String.class);
        assertThat(models.getStatusCode().value()).isEqualTo(200);
        List<Map<String, Object>> data = JsonPath.read(models.getBody(), "$.data");
        assertThat(data).anySatisfy(m -> {
            assertThat(m.get("key")).isEqualTo("mold");
            assertThat(m.get("type")).isEqualTo("IMPORT");
        });
    }

    // ---------------------------------------------------------------- helpers

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    /** app 登录 → token（认证体验流同款姿势，$.data.token）。 */
    private String login(String tenantCode, String username, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.postForEntity(url("/app-api/auth/login"),
                new HttpEntity<>("""
                        {"tenantCode":"%s","username":"%s","password":"%s"}"""
                        .formatted(tenantCode, username, password), headers), String.class);
        assertThat(response.getStatusCode().value()).as("login %s/%s: %s", tenantCode, username,
                response.getBody()).isEqualTo(200);
        return JsonPath.read(response.getBody(), "$.data.token");
    }

    /** multipart 导入请求体（file + modelKey；token 为 null 即未认证的 401 用例）。 */
    private static HttpEntity<MultiValueMap<String, Object>> multipart(String token, byte[] file,
            String modelKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        if (token != null) {
            headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(file) {
            @Override
            public String getFilename() { // RestTemplate FormHttpMessageConverter 需要 filename 分部
                return "molds.xlsx";
            }
        });
        body.add("modelKey", modelKey);
        return new HttpEntity<>(body, headers);
    }

    private static HttpEntity<Void> bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return new HttpEntity<>(headers);
    }

    private static HttpEntity<Void> bearerBytes(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        headers.setAccept(List.of(MediaType.APPLICATION_OCTET_STREAM));
        return new HttpEntity<>(headers);
    }

    /** mold 模型四列（模具编码/名称/规格/状态）xlsx 字节工厂（服务级集成测试同款直写 POI）。 */
    private static byte[] xlsx(String[]... rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("模具");
            writeRow(sheet.createRow(0), new String[] {"模具编码", "名称", "规格", "状态"});
            for (int r = 0; r < rows.length; r++) {
                writeRow(sheet.createRow(r + 1), rows[r]);
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeRow(Row row, String[] cells) {
        for (int c = 0; c < cells.length; c++) {
            row.createCell(c).setCellValue(cells[c]);
        }
    }

    private static RestTemplate noThrowRestTemplate() {
        RestTemplate restTemplate = new RestTemplate();
        restTemplate.setErrorHandler(new ResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) {
                return false;
            }
        });
        return restTemplate;
    }
}
