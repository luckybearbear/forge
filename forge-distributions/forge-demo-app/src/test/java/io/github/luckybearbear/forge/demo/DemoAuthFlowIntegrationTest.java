package io.github.luckybearbear.forge.demo;

import com.jayway.jsonpath.JsonPath;
import io.github.luckybearbear.forge.platform.core.Result;
import io.github.luckybearbear.forge.platform.test.AbstractIntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 8 认证全链路验收（真实 HTTP 链 + Testcontainers PG/Redis）：四服务（tenant/identity/
 * organization/authorization）+ security（TokenAuthFilter/方法安全）+ cache（权限快照）+ audit
 * （访问/错误日志）首次同台组装，种子数据经服务 API 铺底（@ActiveProfiles("test") →
 * {@link DemoDataSeeder}）。
 *
 * <p><b>十场景</b>（brief 全列 + 最终评审 Important-1 补充 + 菜单切片 Task 1）：① 无 token 401 FORGE-0401；
 * ② mfg-admin 登录建模 200；③ 双租户管理员同端点互不可见（判别式隔离经真实认证链）；
 * ④ mold-viewer（仅 mold:read）POST → 403 FORGE-0403；⑤ 角色授权变更 → <b>新登录</b>即生效
 * （权限快照缓存被显式 evict，但旧 token 的 TokenGrant 快照冻结——见
 * {@link #permissionGrantTakesEffectOnReLoginOnly()}）；⑥ logout 后旧 token 401；⑦ 上述流量入
 * api_access_log、未预期异常入 api_error_log；⑧ Modulith 边界保持绿（ModulithBoundaryTest，
 * 本类不重复）；⑨ org 面类级 org:manage 门禁（mold-viewer 调 /app-api/org-units/tree 403，
 * mold-admin 200 对照——org 三控制器门禁的 HTTP 级实证）；⑩ ADMIN token /menus 全量菜单树
 * （菜单切片 Task 1——seeder 的字典全量授权差集机制对新菜单码自动生效）；⑪ 双身份全栈集成验收
 * （tenant-admin-console-identity Task 5 阶段一完成门——{@link #tenantIdentityEntersAdminConsole()}、
 * {@link #unauthorizedMemberSeesEmptyMenuTree()}、{@link #memberSelfPasswordChangeRevokesOldTokens()}）。
 *
 * <p><b>场景 5 的快照语义（本测试组要演示的边界）</b>：权限在<b>登录时</b>进 TokenGrant
 * 快照——改角色授权后旧 token 不含新权限（继续 403）；重新登录经 UserPermissionsQuery 重新
 * 装配（快照缓存已被 RoleService.assignPermissions 显式 evict，不会返回陈旧集）才携带
 * mold:create。token 内权限刷新机制属 Phase 3，本阶段不实现。
 *
 * <p>BoomProbeController：测试专用未预期异常端点（500 兜底 → api_error_log），栖身本测试类
 * （@Bean 注册，包无 .controller.app. → 不加 /app-api 前缀，路径 /test/boom——仍受
 * anyRequest().authenticated() 门禁，须带 token 才能触达）。
 */
@SpringBootTest(classes = {ForgeDemoApplication.class, DemoAuthFlowIntegrationTest.ProbeConfig.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class DemoAuthFlowIntegrationTest extends AbstractIntegrationTest {

    private static final Duration AWAIT = Duration.ofSeconds(10);

    /**
     * 权限字典 seed 固定 id（service-authorization V202611181300）。mold:read 与 seeder 共享同一
     * 常量（{@link DemoDataSeeder#MOLD_READ_PERMISSION_ID}，评审 Minor-6：单一来源防双份硬编码漂移）；
     * mold:create 仅本测试使用，就地声明。
     */
    private static final String MOLD_CREATE_PERMISSION_ID = "0194b480-0000-7000-8000-000000000004";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    // Boot 4 无 TestRestTemplate：直连 RestTemplate + 直通错误处理器（demo 既有范式），4xx/5xx 体可断言
    RestTemplate rest = noThrowRestTemplate();

    // ---- 场景 1：无 token → 401 FORGE-0401（安全链 entryPoint 统一体）----

    @Test
    void anonymousRequestIsRejectedWithForge401() {
        ResponseEntity<String> response = rest.getForEntity(url("/app-api/molds"), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat((String) JsonPath.read(response.getBody(), "$.code")).isEqualTo("FORGE-0401");
    }

    // ---- 场景 2：mfg-admin 登录 → token → POST /app-api/molds 200（@PreAuthorize mold:create）----

    @Test
    void mfgAdminLoginCreatesMold() {
        String token = login("t-mfg", "mfg-admin", "Admin@123");
        ResponseEntity<String> response = rest.exchange(url("/app-api/molds"), HttpMethod.POST,
                json("{\"name\":\"认证链模具\",\"specification\":\"两腔\"}", token), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getBody(), "$.code")).isEqualTo("OK");
        assertThat((String) JsonPath.read(response.getBody(), "$.data.id")).isNotBlank();
    }

    // ---- 场景 3：双租户隔离经真实认证链——mfg token 可见自有模具，mold token 同 id 404 ----

    @Test
    void authenticatedTokensStayTenantIsolated() {
        String mfgToken = login("t-mfg", "mfg-admin", "Admin@123");
        String moldId = createMold(mfgToken, "隔离验证模具");

        ResponseEntity<String> mfgView = rest.exchange(url("/app-api/molds/" + moldId), HttpMethod.GET,
                bearer(mfgToken), String.class);
        assertThat(mfgView.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(mfgView.getBody(), "$.data.name")).isEqualTo("隔离验证模具");

        // 同一 id、同端点、另一租户的合法 token → 判别式过滤命不中 → MOLD-0404（跨租户不可见）
        String moldToken = login("t-mold", "mold-admin", "Admin@123");
        ResponseEntity<String> moldView = rest.exchange(url("/app-api/molds/" + moldId), HttpMethod.GET,
                bearer(moldToken), String.class);
        assertThat(moldView.getStatusCode().value()).isEqualTo(404);
        assertThat((String) JsonPath.read(moldView.getBody(), "$.code")).isEqualTo("MOLD-0404");
    }

    // ---- 场景 4：mold-viewer（VIEWER 角色，仅 mold:read）POST → 403 FORGE-0403 ----

    @Test
    void viewerWithoutCreateAuthorityGetsForge403() {
        String viewerToken = login("t-mold", "mold-viewer", "Viewer@123");
        ResponseEntity<String> response = rest.exchange(url("/app-api/molds"), HttpMethod.POST,
                json("{\"name\":\"越权尝试\",\"specification\":\"一腔\"}", viewerToken), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat((String) JsonPath.read(response.getBody(), "$.code")).isEqualTo("FORGE-0403");
    }

    // ---- 场景 9：org 面类级 org:manage 门禁（最终评审 Important-1 的 HTTP 级实证）----

    /**
     * org 三控制器（org-units/positions/user-positions）类级
     * {@code @PreAuthorize("hasAuthority('org:manage')")}：mold-viewer（仅 mold:read）调
     * GET /app-api/org-units/tree → 403 FORGE-0403；对照 mold-admin（ADMIN 角色，字典全量含
     * org:manage）→ 200——证明 403 源自权限门禁而非端点/装配问题。注解存在性的防回归钉子
     * 在 organization 模块（OrgControllersPreAuthorizeAnnotationTest）；本场景补 HTTP 链实证。
     */
    @Test
    void orgFaceRequiresOrgManageAuthority() {
        String viewerToken = login("t-mold", "mold-viewer", "Viewer@123");
        ResponseEntity<String> denied = rest.exchange(url("/app-api/org-units/tree"), HttpMethod.GET,
                bearer(viewerToken), String.class);
        assertThat(denied.getStatusCode().value()).isEqualTo(403);
        assertThat((String) JsonPath.read(denied.getBody(), "$.code")).isEqualTo("FORGE-0403");

        String adminToken = login("t-mold", "mold-admin", "Admin@123");
        ResponseEntity<String> allowed = rest.exchange(url("/app-api/org-units/tree"), HttpMethod.GET,
                bearer(adminToken), String.class);
        assertThat(allowed.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(allowed.getBody(), "$.code")).isEqualTo("OK");
    }

    // ---- 场景 5：角色授权变更 → 新登录生效；旧 token 快照冻结（Phase 3 才做 token 内刷新）----

    /**
     * 快照语义实证：mold-admin 给 VIEWER 角色加授 mold:create（PUT /app-api/roles/{id}/permissions，
     * 全量替换）后——
     * <ul>
     *   <li><b>旧 token 仍 403</b>：权限集在登录时冻结进 TokenGrant，授权变更不回写既有 token；</li>
     *   <li><b>新登录即 200</b>：RoleService.assignPermissions 已显式 evict 权限快照缓存
     *       （auth:perm:{userId}），重登经 UserPermissionsQuery 重新装配到含 mold:create 的集合
     *       ——缓存即时失效经新登录验证（未 evict 则重登仍命中陈旧快照 → 403）。</li>
     * </ul>
     *
     * <p><b>基线恢复（评审 Important-1）</b>：本场景对 VIEWER 的授权变更是污染性写——场景 4 与
     * 本场景开头的「viewer POST → 403」前置依赖 VIEWER 缺 mold:create 的种子基线。finally 段
     * PUT 回 [mold:read] 恢复基线（方法序无关化：任何执行序下其他场景都不应看到本场景的残留）；
     * 恢复失败仅在主体断言已通过时才报错（不掩盖主体失败——finally 抛异常会替换原始异常）。
     */
    @Test
    void permissionGrantTakesEffectOnReLoginOnly() {
        String staleToken = login("t-mold", "mold-viewer", "Viewer@123");
        ResponseEntity<String> before = rest.exchange(url("/app-api/molds"), HttpMethod.POST,
                json("{\"name\":\"授权前\",\"specification\":\"一腔\"}", staleToken), String.class);
        assertThat(before.getStatusCode().value()).isEqualTo(403);

        String adminToken = login("t-mold", "mold-admin", "Admin@123");
        String viewerRoleId = roleIdByCode(adminToken, "VIEWER");
        boolean bodyCompleted = false;
        try {
            ResponseEntity<String> grant = rest.exchange(url("/app-api/roles/" + viewerRoleId + "/permissions"),
                    HttpMethod.PUT, json("""
                            {"permissionIds":["%s","%s"]}"""
                            .formatted(DemoDataSeeder.MOLD_READ_PERMISSION_ID, MOLD_CREATE_PERMISSION_ID),
                            adminToken),
                    String.class);
            assertThat(grant.getStatusCode().value()).isEqualTo(200);

            // 旧 token：TokenGrant 快照冻结 → 依旧 403（要演示的语义，非缺陷）
            ResponseEntity<String> staleRetry = rest.exchange(url("/app-api/molds"), HttpMethod.POST,
                    json("{\"name\":\"旧token重试\",\"specification\":\"一腔\"}", staleToken), String.class);
            assertThat(staleRetry.getStatusCode().value()).isEqualTo(403);

            // 重新登录：快照缓存已 evict → 新 token 携带 mold:create → 200
            String refreshedToken = login("t-mold", "mold-viewer", "Viewer@123");
            ResponseEntity<String> after = rest.exchange(url("/app-api/molds"), HttpMethod.POST,
                    json("{\"name\":\"授权后\",\"specification\":\"一腔\"}", refreshedToken), String.class);
            assertThat(after.getStatusCode().value()).isEqualTo(200);
            bodyCompleted = true;
        } finally {
            ResponseEntity<String> restore = rest.exchange(url("/app-api/roles/" + viewerRoleId + "/permissions"),
                    HttpMethod.PUT, json("""
                            {"permissionIds":["%s"]}"""
                            .formatted(DemoDataSeeder.MOLD_READ_PERMISSION_ID), adminToken),
                    String.class);
            if (bodyCompleted && restore.getStatusCode().value() != 200) {
                throw new AssertionError("VIEWER baseline restore failed: " + restore.getBody());
            }
        }
    }

    // ---- 场景 10：ADMIN token /menus 全量菜单树（菜单切片 Task 1）----

    /**
     * ADMIN 角色经 TenantInitializationService 的<b>字典全量授权差集</b>机制自动含新菜单码
     * （V202611190000 seed：dashboard/sys-dir/tenant:manage + role:manage 转 MENU；Task 8
     * 追加 seed——V202612111000 exchange:task:view BUTTON→MENU 挂 sys-dir、V202612111100
     * mold-dir/mold-list 两行挂根目录 mold-dir）——admin token 的 /menus 应见全部 MENU 节点
     * + 可见 DIR（祖先链补全），且 API 型权限点（authorities 虽含之）不进菜单树；路由元数据
     * （path/component）随节点下发（前端动态路由的驱动数据）。
     */
    @Test
    void menusForAdminIncludesAllMenuNodes() {
        String token = login("t-mfg", "mfg-admin", "Admin@123");
        ResponseEntity<String> response = rest.exchange(url("/app-api/auth/menus"), HttpMethod.GET,
                bearer(token), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getBody(), "$.code")).isEqualTo("OK");

        // 全 MENU 可见（既有 MENU + Task 8 翻转/新 seed 的 exchange:task:view、mold:list）
        // + DIR 由后代可见性补全；API 码不进树
        List<String> allCodes = JsonPath.read(response.getBody(), "$..code");
        assertThat(allCodes).contains("dashboard", "sys-dir", "tenant:manage", "role:manage",
                "mold-dir", "mold:list", "exchange:task:view");
        assertThat(allCodes).doesNotContain("mold:create", "user:manage", "org:manage");

        // 树形与路由元数据：sys-dir 为根目录，children 按 sort 升序
        // [tenant:manage(110), role:manage(120), exchange:task:view(130)——Task 8 菜单翻转]
        List<String> sysDirChildren = JsonPath.read(response.getBody(),
                "$..[?(@.code=='sys-dir')].children[*].code");
        assertThat(sysDirChildren).containsExactly("tenant:manage", "role:manage", "exchange:task:view");
        List<String> tenantPaths = JsonPath.read(response.getBody(),
                "$..[?(@.code=='tenant:manage')].path");
        assertThat(tenantPaths).containsExactly("/system/tenants");
        List<String> tenantComponents = JsonPath.read(response.getBody(),
                "$..[?(@.code=='tenant:manage')].component");
        assertThat(tenantComponents).containsExactly("system/tenant/index");

        // Task 8 seed 的模具管理根目录：mold-dir(DIR) → mold:list(MENU) 路由元数据下发
        List<String> tenantMenuPaths = JsonPath.read(response.getBody(),
                "$..[?(@.code=='mold-dir')].children[*].code");
        assertThat(tenantMenuPaths).containsExactly("mold:list");
        List<String> moldListPaths = JsonPath.read(response.getBody(),
                "$..[?(@.code=='mold:list')].path");
        assertThat(moldListPaths).containsExactly("/mold/list");
    }

    // ---- 场景 6：logout 吊销当前 token → 旧 token 再用 401 ----

    @Test
    void logoutRevokesOldToken() {
        String token = login("t-mfg", "mfg-admin", "Admin@123");
        ResponseEntity<String> logout = rest.exchange(url("/app-api/auth/logout"), HttpMethod.POST,
                bearer(token), String.class);
        assertThat(logout.getStatusCode().value()).isEqualTo(200);

        ResponseEntity<String> afterLogout = rest.exchange(url("/app-api/molds/any"), HttpMethod.GET,
                bearer(token), String.class);
        assertThat(afterLogout.getStatusCode().value()).isEqualTo(401);
        assertThat((String) JsonPath.read(afterLogout.getBody(), "$.code")).isEqualTo("FORGE-0401");
    }

    // ---- 场景 7：上述流量入 api_access_log；未预期异常入 api_error_log ----

    /**
     * 审计落表断言以<b>唯一标记行</b>关联（评审 Minor-5：不做计数断言——计数无法证明是"本场景
     * 这次请求"落的行）：nanoTime 标记同时进入 POST 请求体（→ body_digest 列）与 GET 路径段
     * （→ path 列），断言携带该标记的行存在即唯一关联。401 不入访问表（日志过滤器在安全链后）。
     */
    @Test
    void authenticatedTrafficIsAudited() {
        String adminToken = login("t-mold", "mold-admin", "Admin@123");
        String marker = "authflow-audit-" + System.nanoTime();

        // 带体 POST（200，标记进 body_digest）+ 唯一路径 GET（业务 404，标记进 path）
        ResponseEntity<String> created = rest.exchange(url("/app-api/molds"), HttpMethod.POST,
                json("{\"name\":\"" + marker + "\",\"specification\":\"两腔\"}", adminToken), String.class);
        assertThat(created.getStatusCode().value()).isEqualTo(200);
        rest.exchange(url("/app-api/molds/" + marker), HttpMethod.GET, bearer(adminToken), String.class);

        Awaitility.await().atMost(AWAIT).untilAsserted(() -> {
            List<Map<String, Object>> postRows = jdbcTemplate.queryForList(
                    "SELECT * FROM api_access_log WHERE path = '/app-api/molds' AND body_digest LIKE ?",
                    "%" + marker + "%");
            assertThat(postRows).as("本次带体 POST 的访问行（body_digest 含唯一标记）").isNotEmpty();
            assertThat(postRows.get(0).get("result_code")).isEqualTo(200);
            assertThat(postRows.get(0).get("tenant_id")).isNotNull(); // TokenAuthFilter 填充的上下文快照

            List<Map<String, Object>> getRows = jdbcTemplate.queryForList(
                    "SELECT * FROM api_access_log WHERE path = ?", "/app-api/molds/" + marker);
            assertThat(getRows).as("本次唯一路径 GET 的访问行").isNotEmpty();
            assertThat(getRows.get(0).get("result_code")).isEqualTo(404); // 业务 404 分支同样入表
        });

        // 未预期异常：测试专用端点抛 IllegalStateException → 500 兜底 → api_error_log 行
        ResponseEntity<String> boom = rest.exchange(url("/test/boom"), HttpMethod.GET,
                bearer(adminToken), String.class);
        assertThat(boom.getStatusCode().value()).isEqualTo(500);
        assertThat(boom.getBody()).contains("FORGE-0500");

        Awaitility.await().atMost(AWAIT).untilAsserted(() -> {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT * FROM api_error_log WHERE exception = ? AND message = ?",
                    IllegalStateException.class.getName(), "demo-authflow-boom");
            assertThat(rows).isNotEmpty();
            assertThat(rows.get(0).get("tenant_id")).isNotNull(); // TokenAuthFilter 填充的上下文快照
            assertThat(rows.get(0).get("stack_digest")).asString().contains("demo-authflow-boom");
        });
    }

    // ---- 场景 11（tenant-admin-console-identity Task 5）：双身份全栈集成验收 ----

    /**
     * 断言①②③④⑤（真实 HTTP 链）：带 tenantCode 经 <b>/admin-api/auth/login</b> 登录租户管理员
     * → MEMBER token（LoginResponse.tenantId 非空）→ /me 双身份形态（MEMBER + tenantId + 业务
     * authorities + username 查表回填）→ /menus 只含授权 MENU → MEMBER token 打平台面
     * /admin-api/tenants 403（类级 {@code hasAuthority('PLATFORM')} 加固——链门槛已放宽为
     * authenticated，平台全局表守卫由注解显式承担）→ 平台管理员原路径（不带 tenantCode）回归
     * /me PLATFORM 形态 + 菜单含平台页。
     *
     * <p><b>/menus 断言口径（用户裁定 A，2026-12-12）</b>：原计划③「不含 {@code tenant:manage}」
     * 是对 demo 种子授权面的错误假设（计划缺陷非行为冲突）——ADMIN 角色经
     * TenantInitializationService 字典全量授权差集天然含该 MENU 码（场景 ⑩ 同口径已实证），
     * 对租户管理员可见本属应有语义。落地口径：正断言 contains 授权面 MENU 集
     * （dashboard/sys-dir/tenant:manage/role:manage）+ 负断言不含非 MENU 型授权码
     * （BUTTON/API 永不进可见树，visibleMenus 既有语义）；「未授权即不可见」负例由
     * {@link #unauthorizedMemberSeesEmptyMenuTree()} 闭环。
     */
    @Test
    void tenantIdentityEntersAdminConsole() {
        // ① 带 tenantCode 经 admin-api 登录租户管理员 → MEMBER token
        String memberBody = adminLoginBody("t-mfg", "mfg-admin", "Admin@123");
        String memberToken = JsonPath.read(memberBody, "$.data.token");
        assertThat((String) JsonPath.read(memberBody, "$.data.tenantId")).isNotBlank();

        // ② /me 双身份形态：MEMBER + tenantId + 业务 authorities + username 查表回填
        ResponseEntity<String> me = rest.exchange(url("/admin-api/auth/me"), HttpMethod.GET,
                bearer(memberToken), String.class);
        assertThat(me.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(me.getBody(), "$.data.userType")).isEqualTo("MEMBER");
        assertThat((String) JsonPath.read(me.getBody(), "$.data.tenantId"))
                .isEqualTo(JsonPath.read(memberBody, "$.data.tenantId"));
        assertThat((String) JsonPath.read(me.getBody(), "$.data.userId"))
                .isEqualTo(JsonPath.read(memberBody, "$.data.userId"));
        assertThat((String) JsonPath.read(me.getBody(), "$.data.username")).isEqualTo("mfg-admin");
        List<String> authorities = JsonPath.read(me.getBody(), "$.data.authorities[*]");
        assertThat(authorities).contains("mold:read", "mold:create");

        // ③ /menus 只含授权 MENU：授权面 MENU 集可见（字典全量授权），非 MENU 型授权码不进树
        ResponseEntity<String> menus = rest.exchange(url("/admin-api/auth/menus"), HttpMethod.GET,
                bearer(memberToken), String.class);
        assertThat(menus.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(menus.getBody(), "$.code")).isEqualTo("OK");
        List<String> menuCodes = JsonPath.read(menus.getBody(), "$..code");
        assertThat(menuCodes).contains("dashboard", "sys-dir", "tenant:manage", "role:manage");
        assertThat(menuCodes).doesNotContain("mold:create", "mold:read", "user:manage", "org:manage");

        // ④ MEMBER token 打平台面 /admin-api/tenants → 403（类级 PLATFORM 加固生效）
        ResponseEntity<String> denied = rest.exchange(url("/admin-api/tenants"), HttpMethod.GET,
                bearer(memberToken), String.class);
        assertThat(denied.getStatusCode().value()).isEqualTo(403);
        assertThat((String) JsonPath.read(denied.getBody(), "$.code")).isEqualTo("FORGE-0403");

        // ⑤ 平台管理员原路径（无 tenantCode）回归：PLATFORM + username + 菜单含平台页
        String platformBody = adminLoginBody(null, "admin", "admin123");
        String platformToken = JsonPath.read(platformBody, "$.data.token");
        assertThat((Object) JsonPath.read(platformBody, "$.data.tenantId")).isNull();
        ResponseEntity<String> platformMe = rest.exchange(url("/admin-api/auth/me"), HttpMethod.GET,
                bearer(platformToken), String.class);
        assertThat(platformMe.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(platformMe.getBody(), "$.data.userType")).isEqualTo("PLATFORM");
        assertThat((String) JsonPath.read(platformMe.getBody(), "$.data.username")).isEqualTo("admin");
        List<String> platformAuthorities = JsonPath.read(platformMe.getBody(), "$.data.authorities[*]");
        assertThat(platformAuthorities).contains("PLATFORM");
        ResponseEntity<String> platformMenus = rest.exchange(url("/admin-api/auth/menus"), HttpMethod.GET,
                bearer(platformToken), String.class);
        assertThat(platformMenus.getStatusCode().value()).isEqualTo(200);
        List<String> platformMenuCodes = JsonPath.read(platformMenus.getBody(), "$..code");
        assertThat(platformMenuCodes).contains("sys-dir", "tenant:manage", "role:manage");
    }

    /**
     * 断言③负例（用户裁定 A 口径第 3 条）：mold-viewer（VIEWER 角色，仅 mold:read——API 型）
     * 经 admin-api 登录后 /menus 为<b>空树</b>——API 码不进可见树、未授权 MENU 不可见，
     * 「MEMBER 只见授权菜单」的未授权侧闭环。
     */
    @Test
    void unauthorizedMemberSeesEmptyMenuTree() {
        String viewerToken = adminLogin("t-mold", "mold-viewer", "Viewer@123");
        ResponseEntity<String> menus = rest.exchange(url("/admin-api/auth/menus"), HttpMethod.GET,
                bearer(viewerToken), String.class);
        assertThat(menus.getStatusCode().value()).isEqualTo(200);
        assertThat((String) JsonPath.read(menus.getBody(), "$.code")).isEqualTo("OK");
        List<Object> nodes = JsonPath.read(menus.getBody(), "$.data");
        assertThat(nodes).as("未授权 MEMBER 的可见菜单树").isEmpty();
    }

    /**
     * 断言⑥（MEMBER 自助改密——app 端只有管理式 PUT /users/{id}/password，此为新增自助通道）：
     * PUT /admin-api/auth/password → 200 且发布 UserPasswordChanged → 既有监听器同步
     * revokeByUserId——改密返回时旧 token 已 401（重登语义）。用 mold-viewer 而非 mfg-admin：
     * 改密是污染性写（mfg-admin/Admin@123 被大量场景依赖），finally 恢复 Viewer@123 基线
     * （恢复路径本身走改密新通道：新密码重登 → 改回 → 旧口令重登验证基线复原；场景 5 同款
     * 「恢复失败仅在主体断言已通过时报错」纪律）。
     */
    @Test
    void memberSelfPasswordChangeRevokesOldTokens() {
        String oldToken = adminLogin("t-mold", "mold-viewer", "Viewer@123");
        boolean changed = false;
        boolean bodyCompleted = false;
        try {
            ResponseEntity<String> change = rest.exchange(url("/admin-api/auth/password"), HttpMethod.PUT,
                    json("""
                            {"oldPassword":"Viewer@123","newPassword":"Viewer@456"}""", oldToken), String.class);
            assertThat(change.getStatusCode().value()).isEqualTo(200);
            assertThat((String) JsonPath.read(change.getBody(), "$.code")).isEqualTo("OK");
            changed = true;

            // 旧 token 已吊销（同步监听器——改密返回时即失效，重登语义）
            ResponseEntity<String> staleMe = rest.exchange(url("/admin-api/auth/me"), HttpMethod.GET,
                    bearer(oldToken), String.class);
            assertThat(staleMe.getStatusCode().value()).isEqualTo(401);
            assertThat((String) JsonPath.read(staleMe.getBody(), "$.code")).isEqualTo("FORGE-0401");
            bodyCompleted = true;
        } finally {
            if (changed) {
                String freshToken = adminLogin("t-mold", "mold-viewer", "Viewer@456");
                ResponseEntity<String> restore = rest.exchange(url("/admin-api/auth/password"), HttpMethod.PUT,
                        json("""
                                {"oldPassword":"Viewer@456","newPassword":"Viewer@123"}""", freshToken),
                        String.class);
                if (bodyCompleted && restore.getStatusCode().value() != 200) {
                    throw new AssertionError("mold-viewer password baseline restore failed: " + restore.getBody());
                }
            }
        }
    }

    // ---- helpers ----

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    /** app 登录 → token（Result&lt;LoginResponse&gt; 包装，$.data.token）。 */
    private String login(String tenantCode, String username, String password) {
        return JsonPath.read(loginBody(tenantCode, username, password), "$.data.token");
    }

    private String loginBody(String tenantCode, String username, String password) {
        ResponseEntity<String> response = rest.postForEntity(url("/app-api/auth/login"),
                json("""
                        {"tenantCode":"%s","username":"%s","password":"%s"}"""
                        .formatted(tenantCode, username, password), null),
                String.class);
        assertThat(response.getStatusCode().value()).as("login %s/%s: %s", tenantCode, username,
                response.getBody()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getBody(), "$.code"))
                .as("login %s/%s: %s", tenantCode, username, response.getBody()).isEqualTo("OK");
        return response.getBody();
    }

    /** admin 端登录（场景 11）→ token：{@code tenantCode} 为 null 时请求体不含该键（平台路径）。 */
    private String adminLogin(String tenantCode, String username, String password) {
        return JsonPath.read(adminLoginBody(tenantCode, username, password), "$.data.token");
    }

    private String adminLoginBody(String tenantCode, String username, String password) {
        String body = tenantCode == null
                ? """
                {"username":"%s","password":"%s"}""".formatted(username, password)
                : """
                {"username":"%s","password":"%s","tenantCode":"%s"}""".formatted(username, password, tenantCode);
        ResponseEntity<String> response = rest.postForEntity(url("/admin-api/auth/login"),
                json(body, null), String.class);
        assertThat(response.getStatusCode().value())
                .as("admin login %s/%s: %s", tenantCode, username, response.getBody()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getBody(), "$.code"))
                .as("admin login %s/%s: %s", tenantCode, username, response.getBody()).isEqualTo("OK");
        return response.getBody();
    }

    private String createMold(String token, String name) {
        ResponseEntity<String> response = rest.exchange(url("/app-api/molds"), HttpMethod.POST,
                json("{\"name\":\"" + name + "\",\"specification\":\"两腔\"}", token), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return JsonPath.read(response.getBody(), "$.data.id");
    }

    /** 当前租户角色列表按 code 找 id（GET /app-api/roles，需 role:manage——管理员 token）。 */
    private String roleIdByCode(String adminToken, String code) {
        ResponseEntity<String> response = rest.exchange(url("/app-api/roles"), HttpMethod.GET,
                bearer(adminToken), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        List<Map<String, Object>> roles = JsonPath.read(response.getBody(), "$.data");
        return roles.stream()
                .filter(role -> code.equals(role.get("code")))
                .map(role -> (String) role.get("id"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("role not found: " + code));
    }

    private static HttpEntity<String> bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return new HttpEntity<>(headers);
    }

    private static HttpEntity<String> json(String body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return new HttpEntity<>(body, headers);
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

    /** 测试专用探针：500 兜底分支（场景 7 的 api_error_log 载体），不进生产上下文。 */
    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfig {

        @Bean
        BoomController boomController() {
            return new BoomController();
        }
    }

    @RestController
    static class BoomController {

        @GetMapping("/test/boom")
        Result<Void> boom() {
            throw new IllegalStateException("demo-authflow-boom");
        }
    }
}
