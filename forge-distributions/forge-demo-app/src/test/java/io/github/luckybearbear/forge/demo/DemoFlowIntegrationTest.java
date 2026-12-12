package io.github.luckybearbear.forge.demo;

import com.jayway.jsonpath.JsonPath;
import io.github.luckybearbear.forge.contract.mold.MoldStatus;
import io.github.luckybearbear.forge.demo.mold.domain.MoldJpaEntity;
import io.github.luckybearbear.forge.demo.mold.domain.MoldRepository;
import io.github.luckybearbear.forge.platform.test.AbstractIntegrationTest;
import io.github.luckybearbear.forge.platform.test.TenantTestSupport;
import io.github.luckybearbear.forge.service.authorization.app.RoleService;
import io.github.luckybearbear.forge.service.authorization.app.UserRoleService;
import io.github.luckybearbear.forge.service.authorization.domain.DataScope;
import io.github.luckybearbear.forge.service.identity.app.UserService;
import io.github.luckybearbear.forge.service.tenant.app.TenantService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 11 连库 + Task 8 认证接入后的全链路 HTTP 流：Testcontainers 真实 PG/Redis，
 * controller 路径 /app-api/*（platform-web 双端前缀），登录态由真实认证链承载
 * （@ActiveProfiles("test") → DemoDataSeeder 铺底 → /app-api/auth/login 取 token →
 * TokenAuthFilter 填充租户上下文）——2b 前的 X-Tenant-Id 测试过滤器已按其 javadoc 预告移除。
 *
 * <p>业务流全程 mfg-admin（t-mfg 租户，ADMIN 角色=全权限）：登记 → 查询 → 报修 → 异步维修单
 * （@ApplicationModuleListener 事务提交后异步投递）。租户隔离/越权/审计的专项验收见
 * {@link DemoAuthFlowIntegrationTest}（八场景）；mold admin 分页列表端点（tenant-admin-console-identity
 * Task 7 = exchange-web-components 冻结计划 Task 2：仓储 keyword 过滤 + /admin-api 面授权门禁）
 * 见 {@link #moldsAdminPage()}；菜单/权限 seed 与存量 ADMIN 授权回填（tenant-admin-console-identity
 * Task 8 = 冻结计划 Task 3）的 JDBC 断言见 {@link #seedMenuAndBackfillAdminGrants()}。
 */
@SpringBootTest(classes = ForgeDemoApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class DemoFlowIntegrationTest extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    TenantService tenantService;

    @Autowired
    MoldRepository moldRepository;

    @Autowired
    RoleService roleService;

    @Autowired
    UserService userService;

    @Autowired
    UserRoleService userRoleService;

    // Boot 4 removed TestRestTemplate (brief was written against Boot 3 API): plain RestTemplate
    // + random port, with a pass-through error handler (TestRestTemplate never threw on 4xx/5xx
    // either) so error bodies stay assertable. Same pattern as starter StarterSmokeTest.
    RestTemplate rest = noThrowRestTemplate();

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private String login() {
        ResponseEntity<String> response = rest.postForEntity(url("/app-api/auth/login"),
                json("{\"tenantCode\":\"t-mfg\",\"username\":\"mfg-admin\",\"password\":\"Admin@123\"}", null),
                String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return JsonPath.read(response.getBody(), "$.data.token");
    }

    /** GET 统一携带登录 token（与 POST 同一登录态，保证登记/查询/报修/维修单同租户可见）。 */
    private ResponseEntity<String> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return rest.exchange(url(path), HttpMethod.GET, new HttpEntity<Void>(headers), String.class);
    }

    private static HttpEntity<String> json(String body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return new HttpEntity<>(body, headers);
    }

    @Test
    void fullFlowRegisterFindRepairAndMaintenanceOrder() {
        String token = login();

        // 1. 登记模具（mfg-admin 持 mold:create）
        ResponseEntity<String> register = rest.postForEntity(url("/app-api/molds"),
                json("{\"name\":\"测试模具\",\"specification\":\"两腔\"}", token), String.class);
        assertThat(register.getStatusCode().value()).isEqualTo(200);
        String moldId = JsonPath.read(register.getBody(), "$.data.id");
        assertThat((String) JsonPath.read(register.getBody(), "$.data.status")).isEqualTo("IN_SERVICE");

        // 2. 查询（同租户可见）
        ResponseEntity<String> found = get("/app-api/molds/" + moldId, token);
        assertThat((String) JsonPath.read(found.getBody(), "$.code")).isEqualTo("OK");

        // 3. 不存在 → MOLD-0404 + HTTP 404
        ResponseEntity<String> missing = get("/app-api/molds/missing", token);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat((String) JsonPath.read(missing.getBody(), "$.code")).isEqualTo("MOLD-0404");

        // 4. 校验失败 → FORGE-0400 + 400 + 字段 map
        ResponseEntity<String> invalid = rest.postForEntity(url("/app-api/molds"),
                json("{\"name\":\"\",\"specification\":\"x\"}", token), String.class);
        assertThat(invalid.getStatusCode().value()).isEqualTo(400);
        assertThat((String) JsonPath.read(invalid.getBody(), "$.code")).isEqualTo("FORGE-0400");
        // (String) cast: uncast generic JsonPath.read makes assertThat overload resolution ambiguous
        assertThat((String) JsonPath.read(invalid.getBody(), "$.data.name")).isNotBlank();

        // 5. 报修 → 异步事件（@ApplicationModuleListener：事务提交后异步投递 + event_publication 登记）
        ResponseEntity<String> repair = rest.postForEntity(url("/app-api/molds/" + moldId + "/repairs"),
                json("{\"description\":\"导柱磨损\"}", token), String.class);
        assertThat((String) JsonPath.read(repair.getBody(), "$.code")).isEqualTo("OK");

        // 6. 等待 maintenance 生成维修单（异步），并验证契约查询补全的模具名
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            ResponseEntity<String> orders = get("/app-api/maintenances?moldId=" + moldId, token);
            List<?> items = JsonPath.read(orders.getBody(), "$.data");
            assertThat(items).hasSize(1);
            assertThat((String) JsonPath.read(orders.getBody(), "$.data[0].moldName"))
                    .isEqualTo("测试模具");
            assertThat((String) JsonPath.read(orders.getBody(), "$.data[0].description"))
                    .isEqualTo("导柱磨损");
        });

        // 7. 维修单详情
        ResponseEntity<String> orderList = get("/app-api/maintenances?moldId=" + moldId, token);
        String orderId = JsonPath.read(orderList.getBody(), "$.data[0].id");
        ResponseEntity<String> detail = get("/app-api/maintenances/" + orderId, token);
        assertThat((String) JsonPath.read(detail.getBody(), "$.code")).isEqualTo("OK");
    }

    @Test
    void openApiAndHealthAreServed() {
        assertThat(rest.getForEntity(url("/v3/api-docs"), String.class).getStatusCode().value())
                .isEqualTo(200);
        assertThat(rest.getForEntity(url("/actuator/health"), String.class).getStatusCode().value())
                .isEqualTo(200);
        // /app-api 前缀已进 OpenAPI 文档（springdoc 随 handler mapping 自动暴露新路径）
        String docs = rest.getForEntity(url("/v3/api-docs"), String.class).getBody();
        assertThat(docs).contains("/app-api/molds");
        assertThat(docs).contains("/app-api/maintenances");
    }

    // ---- mold admin 分页列表（tenant-admin-console-identity Task 7 = 冻结计划 Task 2）----

    /**
     * 冻结 Task 2 Step 1（仓储）+ Step 3（控制器）并入一用例：
     * <ol>
     *   <li><b>仓储</b>：{@code pageBy(keyword, pageable)}——keyword 大小写不敏感 contains
     *       （moldNumber/name），只回匹配两行且定序 {@code moldNumber asc, m.id asc} 沿用；
     *       {@code pageBy(null, ...)} 回全量。</li>
     *   <li><b>控制器</b>：持 {@code mold:list} 的用户经 admin 面登录 GET /admin-api/molds → 200
     *       （Result 壳 code=OK，data 为 MoldView 形状）；仅持 mold:read 的用户（mold-viewer）→
     *       403 FORGE-0403。</li>
     * </ol>
     *
     * <p><b>权限夹具自建（T15 Ruling：auth_permission 行测试自建，不依赖 seed）</b>：mold:list
     * 权限字典行 seed 迁移在冻结 Task 3 才落——本用例自建（固定 id {@code perm-it-mold-list}，
     * {@code ON CONFLICT (code) WHERE deleted=FALSE DO NOTHING} 兼容 seed 行在场后的幂等重跑）；
     * 授权走专用夹具角色/用户（角色创建 + 全量替换授码 + 用户绑定，同 {@code DemoDataSeeder}
     * 范式）而非改授 ADMIN/VIEWER——不污染种子基线，且新 userId 无权限快照缓存（授权即时生效，
     * 免 evict 时序依赖）。token 取 admin 面登录（MEMBER 形态，阶段一 Task 2 语义），与端点所在
     * /admin-api 面同构。
     */
    @Test
    void moldsAdminPage() {
        // 0. mold:list 权限行自建（全局表，无租户上下文）
        jdbcTemplate.update("""
                INSERT INTO auth_permission (id, code, name, type, created_at, version, deleted)
                VALUES ('perm-it-mold-list', 'mold:list', '模具列表', 'API', now(), 0, FALSE)
                ON CONFLICT (code) WHERE deleted = FALSE DO NOTHING""");
        String moldListPermissionId = jdbcTemplate.queryForObject(
                "SELECT id FROM auth_permission WHERE code = 'mold:list' AND deleted = FALSE",
                String.class);

        String tenantId = tenantService.findByCode("t-mfg").id();

        // 1. 夹具：三模具（moldNumber 前缀区分，nanoTime 防跨用例撞 (tenant_id, mold_number) 唯一索引）
        //    + 仅持 mold:list 的角色/用户（判别式多租户：模具与角色/用户/绑定均在 t-mfg 上下文落库）
        String prefix = "pgl" + System.nanoTime();
        TenantTestSupport.runAs(tenantId, () -> {
            moldRepository.save(new MoldJpaEntity(prefix + "-a1", "分页模具一", "规格A",
                    MoldStatus.IN_SERVICE));
            moldRepository.save(new MoldJpaEntity(prefix + "-a2", "分页模具二", "规格B",
                    MoldStatus.IN_SERVICE));
            moldRepository.save(new MoldJpaEntity(prefix + "-b1", "分页模具三", "规格C",
                    MoldStatus.UNDER_MAINTENANCE));
            String roleId = roleService.create("MOLD_LISTER", "模具列表夹具", DataScope.SELF).id();
            roleService.assignPermissions(roleId, Set.of(moldListPermissionId));
            String userId = userService.create("mold-lister", null, "Lister@123").id();
            userRoleService.assignToUser(userId, Set.of(roleId));
        });

        // 2. 仓储断言（查询同样须租户上下文——无上下文判别式落平台租户 "0" 恒空，
        //    ForgeTenantIdentifierResolver）：keyword 大写传入证明不分大小写；匹配两行且定序正确
        Page<MoldJpaEntity> matched = TenantTestSupport.runAsResult(tenantId,
                () -> moldRepository.pageBy(prefix.toUpperCase() + "-A", PageRequest.of(0, 20)));
        assertThat(matched.getContent())
                .extracting(MoldJpaEntity::getMoldNumber)
                .containsExactly(prefix + "-a1", prefix + "-a2");
        // null → 不过滤回全量（本用例三行夹具都在场；同租户其他用例模具不撞前缀）
        Page<MoldJpaEntity> all = TenantTestSupport.runAsResult(tenantId,
                () -> moldRepository.pageBy(null, PageRequest.of(0, 20)));
        assertThat(all.getContent())
                .extracting(MoldJpaEntity::getMoldNumber)
                .contains(prefix + "-a1", prefix + "-a2", prefix + "-b1");

        // 3. 控制器：MEMBER token GET /admin-api/molds?keyword=&page=&size= → 200 + MoldView 形状
        String listerToken = adminLogin("t-mfg", "mold-lister", "Lister@123");
        ResponseEntity<String> ok = get("/admin-api/molds?keyword=" + prefix.toUpperCase()
                + "-A&page=0&size=20", listerToken);
        assertThat(ok.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(ok.getBody(), "$.code")).isEqualTo("OK");
        List<String> matchedNumbers = JsonPath.read(ok.getBody(), "$.data[*].moldNumber");
        assertThat(matchedNumbers).containsExactly(prefix + "-a1", prefix + "-a2");
        assertThat((String) JsonPath.read(ok.getBody(), "$.data[0].id")).isNotBlank();
        assertThat((String) JsonPath.read(ok.getBody(), "$.data[0].name")).isEqualTo("分页模具一");
        assertThat((String) JsonPath.read(ok.getBody(), "$.data[0].specification")).isEqualTo("规格A");
        assertThat((String) JsonPath.read(ok.getBody(), "$.data[0].status")).isEqualTo("IN_SERVICE");

        // 无 keyword → 全量
        ResponseEntity<String> unfiltered = get("/admin-api/molds?page=0&size=20", listerToken);
        assertThat(unfiltered.getStatusCode().value()).isEqualTo(200);
        List<String> allNumbers = JsonPath.read(unfiltered.getBody(), "$.data[*].moldNumber");
        assertThat(allNumbers).contains(prefix + "-a1", prefix + "-a2", prefix + "-b1");

        // 4. 403：仅持 mold:read 的用户（mold-viewer，VIEWER 角色）——mold:list 未授权即 FORGE-0403
        String viewerToken = adminLogin("t-mold", "mold-viewer", "Viewer@123");
        ResponseEntity<String> denied = get("/admin-api/molds?page=0&size=20", viewerToken);
        assertThat(denied.getStatusCode().value()).isEqualTo(403);
        assertThat((String) JsonPath.read(denied.getBody(), "$.code")).isEqualTo("FORGE-0403");
    }

    /** admin 端登录（/admin-api/auth/login 带 tenantCode → MEMBER token，阶段一 Task 2 语义）。 */
    private String adminLogin(String tenantCode, String username, String password) {
        ResponseEntity<String> response = rest.postForEntity(url("/admin-api/auth/login"),
                json("""
                        {"tenantCode":"%s","username":"%s","password":"%s"}"""
                        .formatted(tenantCode, username, password), null),
                String.class);
        assertThat(response.getStatusCode().value())
                .as("admin login %s/%s: %s", tenantCode, username, response.getBody()).isEqualTo(200);
        return JsonPath.read(response.getBody(), "$.data.token");
    }

    // ---- 菜单/权限 seed + 存量 ADMIN 授权回填（tenant-admin-console-identity Task 8 = 冻结计划 Task 3）----

    /**
     * 冻结 Task 3 Step 1 的失败 JDBC 断言（迁移在 Step 2 才落，先红）：
     * <ol>
     *   <li>①模具管理两行 seed 在场——DIR（{@code mold-dir}，path {@code /mold}，icon Coin，
     *       sort 50）+ MENU（{@code mold:list}，parent 挂 DIR、path {@code /mold/list}、
     *       component {@code demo/mold/index}、icon Grid、sort 110、visible TRUE——冻结 Interfaces
     *       逐列钉死，防「行在而菜单不可用」半态）；</li>
     *   <li>②{@code exchange:task:view} 行菜单翻转齐全——<b>type=MENU</b>（本计划差异点：
     *       visibleMenus 只认 MENU 型，漏翻=菜单对所有人不可见且无测试红——Review Focus 5；
     *       role:manage 先例实际含 SET type='MENU'，冻结文本漏写）+ path/component/parent/icon/sort。</li>
     *   <li>③存量回填：<b>每一条</b> {@code code='ADMIN'} 角色对四码（mold-dir/mold:list/
     *       mold:import/mold:export）均有 auth_role_permission 行（join 计数断言 = 4×角色数）。</li>
     *   <li>④VIEWER 角色（seeder 建，仅 mold:read）不持 mold:list——回填只扫 ADMIN，窄权不自动扩张。</li>
     * </ol>
     *
     * <p><b>不计数 auth_permission 总行数</b>（Task 7 跨任务备忘）：全局表测试期被夹具行污染，
     * 行数断言脆弱——逐码 existence 断言天然免疫。全局表查询在无租户上下文线程直接执行
     * （auth_permission/auth_role 判别式豁免或全局，与 Task 7 夹具 INSERT 同口径）。</p>
     */
    @Test
    void seedMenuAndBackfillAdminGrants() {
        // ① 模具管理 DIR + MENU 两行（冻结 Interfaces 逐列）
        Map<String, Object> moldDir = permissionRow("mold-dir");
        assertThat(moldDir.get("type")).isEqualTo("DIR");
        assertThat(moldDir.get("path")).isEqualTo("/mold");
        assertThat(moldDir.get("icon")).isEqualTo("Coin");
        assertThat(moldDir.get("sort")).isEqualTo(50);

        Map<String, Object> moldList = permissionRow("mold:list");
        assertThat(moldList.get("type")).isEqualTo("MENU");
        assertThat(moldList.get("name")).isEqualTo("模具管理");
        assertThat(moldList.get("parent_id")).isEqualTo(moldDir.get("id"));
        assertThat(moldList.get("path")).isEqualTo("/mold/list");
        assertThat(moldList.get("component")).isEqualTo("demo/mold/index");
        assertThat(moldList.get("icon")).isEqualTo("Grid");
        assertThat(moldList.get("sort")).isEqualTo(110);
        assertThat(moldList.get("visible")).isEqualTo(true);
        // version=0 钉死（task8-review I-1 防回潮）：漏列则 @Version(Long) 乐观锁首脏更新 NPE
        // （DEFECT-1，V202611190100 同缺陷补丁先例）——seed 行显式 version=0 为仓库既定口径；
        // BIGINT 列 JDBC getObject 返回 Long，经 Number.longValue() 比较免装箱类型歧义
        assertThat(((Number) moldDir.get("version")).longValue())
                .as("乐观锁 version 非空（DEFECT-1 防回潮）").isEqualTo(0L);
        assertThat(((Number) moldList.get("version")).longValue()).isEqualTo(0L);

        // ② exchange:task:view 菜单翻转（差异点：type=MENU）+ 路由元数据齐全
        Map<String, Object> exchTask = permissionRow("exchange:task:view");
        assertThat(exchTask.get("type")).as("差异点：BUTTON→MENU 翻转（Review Focus 5）")
                .isEqualTo("MENU");
        assertThat(exchTask.get("parent_id")).isEqualTo("perm-node-dir-sys");
        assertThat(exchTask.get("path")).isEqualTo("/exchange/tasks");
        assertThat(exchTask.get("component")).isEqualTo("exchange/task/index");
        assertThat(exchTask.get("icon")).isEqualTo("Tickets");
        assertThat(exchTask.get("sort")).isEqualTo(130);
        assertThat(exchTask.get("visible")).isEqualTo(true);

        // ③ 存量回填：每一条 ADMIN 角色四码齐（join 计数 = 4×角色数；先守底防空集 vacuous 绿）
        Integer adminRoles = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM auth_role WHERE code = 'ADMIN' AND deleted = FALSE",
                Integer.class);
        assertThat(adminRoles).as("种子 ADMIN 角色在场（t-mfg/t-mold 各一）").isGreaterThanOrEqualTo(2);
        Integer grantedPairs = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM auth_role r
                JOIN auth_role_permission rp ON rp.role_id = r.id AND rp.deleted = FALSE
                JOIN auth_permission p ON p.id = rp.permission_id AND p.deleted = FALSE
                WHERE r.code = 'ADMIN' AND r.deleted = FALSE
                  AND p.code IN ('mold-dir', 'mold:list', 'mold:import', 'mold:export')""",
                Integer.class);
        assertThat(grantedPairs).as("每条 ADMIN 角色四码授权行齐（幂等回填后无缺无重）")
                .isEqualTo(4 * adminRoles);

        // ④ VIEWER 窄权不自动扩张（先守底防 VIEWER 缺席的 vacuous 绿）
        Integer viewerRoles = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM auth_role WHERE code = 'VIEWER' AND deleted = FALSE",
                Integer.class);
        assertThat(viewerRoles).as("种子 VIEWER 角色在场（t-mold）").isGreaterThanOrEqualTo(1);
        Integer viewerWithMoldList = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM auth_role r
                JOIN auth_role_permission rp ON rp.role_id = r.id AND rp.deleted = FALSE
                JOIN auth_permission p ON p.id = rp.permission_id AND p.deleted = FALSE
                WHERE r.code = 'VIEWER' AND r.deleted = FALSE AND p.code = 'mold:list'""",
                Integer.class);
        assertThat(viewerWithMoldList).as("VIEWER 不持 mold:list").isZero();
    }

    /** 按 code 取权限字典行（deleted=FALSE）；行缺失时 queryForMap 直接抛错即红。 */
    private Map<String, Object> permissionRow(String code) {
        return jdbcTemplate.queryForMap("""
                SELECT id, code, name, type, parent_id, path, component, icon, sort, visible, version
                FROM auth_permission WHERE code = ? AND deleted = FALSE""", code);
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
