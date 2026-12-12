package io.github.luckybearbear.forge.exchange;

import io.github.luckybearbear.forge.platform.security.token.StoredToken;
import io.github.luckybearbear.forge.platform.security.token.TokenGrant;
import io.github.luckybearbear.forge.platform.security.token.TokenStore;
import io.github.luckybearbear.forge.platform.test.AbstractIntegrationTest;
import io.github.luckybearbear.forge.platform.test.TenantTestSupport;
import io.github.luckybearbear.forge.service.exchange.app.ExchangeTaskService;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * admin 面真实 token 形态集成测试（exchange-web-components 冻结计划 Task 1 Step 5 + tenant
 * 计划 Task 6 差异点①②）：走 {@code /admin-api/exchange/...} 全链路（双端前缀由包名
 * {@code controller.admin.} 自动映射），断言<strong>不依赖 addFilters=false 模拟形态</strong>——
 * webEnvironment RANDOM_PORT + 真实安全链（forge-security-starter 测试类路径：TokenAuthFilter
 * 注证 + {@code /admin-api/**} authenticated 门 + @EnableMethodSecurity 业务码 @PreAuthorize
 * 直接生效），bearer token 经 {@link TokenStore}（Redis 容器）真实签发——
 * TenantServiceIntegrationTest Task 1 Step 4 的 403 断言同款范式。
 *
 * <p>断言面：MEMBER token（业务码全）models → template（attachment）→ multipart imports 建任务
 * → 真实异步轮询终态 → tasks 列表含该任务 → 错误报告下载 200；{@code .xlsm} 名义上传 → 415
 * （Review Focus 5，admin 端宏拒绝与 app 端同构）；差异点②：PLATFORM token 打业务端点 → 403
 * FORGE-0403（业务码不含 PLATFORM 豁免，tenant spec §5 显式拒绝）+ 业务码直接生效负例
 * （无 view → models 403、缺 exchange:import → imports 403）。
 *
 * <p>不并入 {@code ExchangeFlowIntegrationTest} 的原因：该类 @AutoConfigureMockMvc(addFilters=false)
 * 是类级钉死（模拟形态），而 admin 断言须真实安全链——独立 RANDOM_PORT 类挂同一 TestApp
 * 装配与 xlsx 夹具单源（复用 {@link ExchangeFlowIntegrationTest#TestApp} 与其 xlsx 字节工厂），
 * 装配零复制。租户/用户 id 与该类全错开（共享同库，判别式隔离）。
 */
@SpringBootTest(classes = ExchangeFlowIntegrationTest.TestApp.class, properties = {
        "forge.storage.type=local",
        "forge.exchange.max-concurrent-tasks=2",
        "forge.exchange.chunk-size=2"},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ExchangeAdminApiIntegrationTest extends AbstractIntegrationTest {

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Autowired TokenStore tokenStore;
    @Autowired ExchangeTaskService tasks;

    @LocalServerPort
    int port;

    /** Boot 4 无 TestRestTemplate：裸 RestTemplate + 透传 handler（不抛 4xx/5xx），starter/tenant 集成测试同款。 */
    RestTemplate rest = noThrowRestTemplate();

    // ------------------------------------------------ ① MEMBER 全链路镜像（真实 token 形态）

    @Test
    void adminApiEndpointsMirrorAppWithRealMemberToken() {
        String tenant = "t-it-admin";
        String user = "u-it-admin";
        Set<String> authorities = Set.of("exchange:task:view", "exchange:import", "it:import");
        String token = tokenStore.create(
                new TokenGrant(user, tenant, "MEMBER", authorities), Duration.ofHours(8)).token();

        // models：/admin-api 前缀映射 + 方法级业务码放行（链 authenticated 门亦经真实 token 过）
        ResponseEntity<String> models = rest.exchange(url("/admin-api/exchange/models"),
                HttpMethod.GET, new HttpEntity<>(bearer(token)), String.class);
        assertThat(models.getStatusCode().value()).isEqualTo(200);
        assertThat(models.getBody()).contains("\"code\":\"OK\"")
                .contains("\"key\":\"it\"").contains("\"type\":\"IMPORT\"").contains("\"type\":\"EXPORT\"");

        // template：attachment disposition（与 app 端同源生成）
        ResponseEntity<byte[]> template = rest.exchange(url("/admin-api/exchange/models/it/template"),
                HttpMethod.GET, new HttpEntity<>(bearer(token)), byte[].class);
        assertThat(template.getStatusCode().value()).isEqualTo(200);
        assertThat(template.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .contains("attachment").contains("filename*=UTF-8''");
        assertThat(template.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).contains(XLSX_MIME);
        assertThat(template.getBody()[0]).isEqualTo((byte) 0x50); // 真实 xlsx 字节（PK 魔数）
        assertThat(template.getBody()[1]).isEqualTo((byte) 0x4B);

        // multipart imports：经真实链建任务（magic 守卫 → store → 权限双查 → 异步投递）
        ResponseEntity<String> created = rest.exchange(url("/admin-api/exchange/imports"),
                HttpMethod.POST,
                multipartEntity(token, "in.xlsx", ExchangeFlowIntegrationTest.xlsx(
                        new String[] {"M01", "在用"},
                        new String[] {"M02", "停用"},
                        new String[] {"M03", "随便写"}), "it"),
                String.class);
        assertThat(created.getStatusCode().value()).isEqualTo(200);
        assertThat(created.getBody()).contains("\"code\":\"OK\"")
                .contains("\"type\":\"IMPORT\"").contains("\"status\":\"PENDING\"")
                .contains("\"modelKey\":\"it\"");
        String taskId = extractId(created.getBody());

        // 真实异步执行至终态：PARTIAL_SUCCESS 3/2/1 + 错误报告在场
        ExchangeTaskEntity done = awaitTerminal(tenant, taskId);
        assertThat(done.getStatus()).isEqualTo(ExchangeTaskStatus.PARTIAL_SUCCESS);
        assertThat(done.getProcessedRows()).isEqualTo(3);
        assertThat(done.getSuccessRows()).isEqualTo(2);
        assertThat(done.getErrorRows()).isEqualTo(1);
        assertThat(done.getErrorReportFileId()).isNotNull();
        assertThat(done.getResultFileId()).isNull();

        // tasks 列表含该任务（admin 面分页端点）
        ResponseEntity<String> list = rest.exchange(url("/admin-api/exchange/tasks"),
                HttpMethod.GET, new HttpEntity<>(bearer(token)), String.class);
        assertThat(list.getStatusCode().value()).isEqualTo(200);
        assertThat(list.getBody()).contains(taskId);

        // 错误报告下载：attachment + 真实 xlsx 字节
        ResponseEntity<byte[]> report = rest.exchange(
                url("/admin-api/exchange/tasks/" + taskId + "/files/" + done.getErrorReportFileId()),
                HttpMethod.GET, new HttpEntity<>(bearer(token)), byte[].class);
        assertThat(report.getStatusCode().value()).isEqualTo(200);
        assertThat(report.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment");
        assertThat(report.getBody()[0]).isEqualTo((byte) 0x50);
        assertThat(report.getBody()[1]).isEqualTo((byte) 0x4B);

        // .xlsm 名义上传 → 415 EXCH-0415（Review Focus 5：admin 端宏拒绝不回归，守卫单源）
        ResponseEntity<String> macro = rest.exchange(url("/admin-api/exchange/imports"),
                HttpMethod.POST,
                multipartEntity(token, "macro.xlsm", ExchangeFlowIntegrationTest.xlsx(
                        new String[] {"M01", "在用"}), "it"),
                String.class);
        assertThat(macro.getStatusCode().value()).isEqualTo(415);
        assertThat(macro.getBody()).contains("EXCH-0415");
    }

    // ------------------------------------------------ ② PLATFORM → 403 + 业务码直接生效（差异点）

    @Test
    void platformTokenAndMissingBusinessCodesGet403OnAdminBusinessEndpoints() {
        String tenant = "t-it-admin-pin";

        // 差异点②：PLATFORM token 打业务端点 → 403（业务码不含 PLATFORM 豁免，tenant spec §5
        // 显式拒绝——PLATFORM 无租户上下文，业务数据对其无意义）
        String platformToken = tokenStore.create(
                new TokenGrant("u-it-admin-plat", null, "PLATFORM", Set.of("PLATFORM")),
                Duration.ofHours(8)).token();
        ResponseEntity<String> platform = rest.exchange(url("/admin-api/exchange/models"),
                HttpMethod.GET, new HttpEntity<>(bearer(platformToken)), String.class);
        assertThat(platform.getStatusCode().value()).isEqualTo(403);
        assertThat(platform.getBody()).contains("FORGE-0403");

        // 业务码直接生效：MEMBER 无 exchange:task:view → models 403（链 authenticated 已过，
        // 方法安全业务码拦截——admin 面不是 authenticated 即全放行）
        String noViewToken = tokenStore.create(
                new TokenGrant("u-it-admin-noview", tenant, "MEMBER", Set.of("it:import")),
                Duration.ofHours(8)).token();
        ResponseEntity<String> noView = rest.exchange(url("/admin-api/exchange/models"),
                HttpMethod.GET, new HttpEntity<>(bearer(noViewToken)), String.class);
        assertThat(noView.getStatusCode().value()).isEqualTo(403);
        assertThat(noView.getBody()).contains("FORGE-0403");

        // 建任务功能级码：MEMBER 有 view+模型码无 exchange:import → imports 403（方法级守卫
        // 先于建任务——该租户任务行零落库，403 不产生副作用）
        String noImportToken = tokenStore.create(
                new TokenGrant("u-it-admin-noimport", tenant, "MEMBER",
                        Set.of("exchange:task:view", "it:import")), Duration.ofHours(8)).token();
        ResponseEntity<String> noImport = rest.exchange(url("/admin-api/exchange/imports"),
                HttpMethod.POST,
                multipartEntity(noImportToken, "in.xlsx", ExchangeFlowIntegrationTest.xlsx(
                        new String[] {"M01", "在用"}), "it"),
                String.class);
        assertThat(noImport.getStatusCode().value()).isEqualTo(403);
        assertThat(noImport.getBody()).contains("FORGE-0403");
        List<ExchangeTaskEntity> none = TenantTestSupport.runAsResult(tenant,
                () -> tasks.page(null, null, org.springframework.data.domain.PageRequest.of(0, 20))
                        .getContent());
        assertThat(none).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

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

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return headers;
    }

    /** multipart 请求实体：bearer 头 + multipart 类型 + file（带文件名的字节资源）+ modelKey。 */
    private static HttpEntity<MultiValueMap<String, Object>> multipartEntity(String token,
            String filename, byte[] content, String modelKey) {
        HttpHeaders headers = bearer(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        body.add("modelKey", modelKey);
        return new HttpEntity<>(body, headers);
    }

    /** executor 异步等待：Awaitility 轮询任务行至终态（判别式需在任务租户上下文内读）。 */
    private ExchangeTaskEntity awaitTerminal(String tenantId, String taskId) {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100))
                .until(() -> TenantTestSupport.runAsResult(tenantId,
                        () -> tasks.get(taskId).getStatus())
                        .name().matches("SUCCESS|PARTIAL_SUCCESS|FAILED|CANCELED"));
        return TenantTestSupport.runAsResult(tenantId, () -> tasks.get(taskId));
    }

    private static String extractId(String body) {
        return body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }
}
