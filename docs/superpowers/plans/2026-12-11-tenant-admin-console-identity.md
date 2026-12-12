# 租户身份进管理台 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:subagent-driven-development。TDD，每任务一提交，评审 Critical/Important 清零后进下一任务。

**Goal:** 租户用户以 MEMBER 身份登录管理台（admin-api），链门槛放宽为 authenticated + 平台面显式加固与钉子防漏；阶段二复活 excel-web-components 冻结的 admin 端点与页面。

**Architecture:** 安全链一行放宽 + 存量平台控制器显式 `@PreAuthorize` 收敛 + demo 全装配 classpath 架构钉子防漏；登录/改密在 identity `AuthService` 按 `tenantCode`/`userType` 分流复用既有恒时路径；前端仅登录页与显示名两处。

**Tech Stack:** Spring Security 7（方法安全 override 语义）/ Spring Boot 4 / Vue 3 + Element Plus / vitest。

**Spec:** `docs/superpowers/specs/2026-12-11-tenant-admin-console-identity-design.md`（阶段二复用 `docs/superpowers/specs/2026-12-11-exchange-web-components-design.md` §3/§4 与计划 Task 1/2/3/7/8）

## Global Constraints

- 后端：`${revision}`、无 Lombok、conventional + 中文提交、单任务单提交、main 直推；JDK 25（`JAVA_HOME="D:/devloper/soft/jdk-25.0.5+8"`，源 `.superpowers/sdd/2026-11-18-p3-priority/jdk25-path.txt`）
- 集成测试全容器化（无 Docker 自动 skip）；后端基线 317 用例（39c6d2d 后）不回归；前端基线 shared 32 / admin 74 不回归，`pnpm lint / test / build` 全绿
- **错误码复用不新增**：凭据错误恒 `IDENT_BAD_CREDENTIALS`（双分支同码同文案）；租户分支 `TENANT-0404`/`TENANT-0423` 与 app 端同构可见（不掩蔽）
- **方法安全 override 语义**（spring-security 7.1.2 字节码实证）：方法级 `@PreAuthorize` 覆盖类级——javadoc/注释按此落笔，**禁止**类级+方法级双声明（钉子第 2 条会红）
- 菜单可见性（`visibleMenus`：PLATFORM 超级 OR code∈authorities，仅 type=MENU 进树）**零改动**
- Long→String 契约（前端 DTO 计数字段 string）；前端 id 一律 string

## Review Focus

1. **链放宽后的平台面收敛**：MEMBER token（有业务 authorities）访问租户/套餐/权限字典平台端点必须 403——钉子扫描 + tenant 服务集成 403 断言双保险（Task 1）。
2. **双声明陷阱**：类级 PLATFORM 控制器上加方法级业务码注解=替换成宽表达式——钉子第 2 条断言即红（Task 1）。
3. **login permitAll 豁免**：AuthAdminController 不挂类级的前提下，匿名 `/admin-api/auth/login` 必须仍非 403（permitAll 先匹配）——security-starter 集成断言钉死（Task 1）。
4. **凭据防枚举双分支**：adminLogin 带/不带 tenantCode 的密码错误路径同码同文案、各恰一次等代价 bcrypt（恒时经既有 `constantTimeVerified` 结构性保证）——identity 单测钉死（Task 2）。
5. **`exchange:task:view` 菜单翻转**：UPDATE 须带 `type='MENU'`，否则菜单对所有人不可见且无测试红——Task 8 JDBC 断言 type=MENU 且 path/component 齐全。

---

### Task 1: 链门槛放宽 + 平台面加固 + 架构钉子

**Files:**
- Modify: `forge-starters/forge-security-starter/src/main/java/io/github/luckybearbear/forge/starter/security/ForgeSecurityAutoConfiguration.java`（`/admin-api/**` 规则 `hasAuthority("PLATFORM")` → `authenticated()`；javadoc 按 override 语义修订，标注 Task 6 Important-2 裁定被本 spec 修订）
- Modify: `forge-starters/forge-security-starter/src/test/java/io/github/luckybearbear/forge/starter/security/SecurityStarterIntegrationTest.java`（`adminApiRequiresPlatformAuthority` 改写为 `adminApiRequiresAuthentication`：MEMBER→200、PLATFORM→200、无 token→401、匿名 `/admin-api/auth/login` 非 403）
- Modify: `forge-services/forge-service-tenant/src/main/java/io/github/luckybearbear/forge/service/tenant/controller/admin/TenantAdminController.java`、同目录 `TenantPackageAdminController.java`、`forge-services/forge-service-authorization/src/main/java/io/github/luckybearbear/forge/service/authorization/controller/admin/PermissionAdminController.java`（各加类级 `@PreAuthorize("hasAuthority('PLATFORM')")`）
- Modify: `forge-services/forge-service-identity/src/main/java/io/github/luckybearbear/forge/service/identity/controller/admin/AuthAdminController.java`（`/me`、`/menus`、`/password`、`/logout` 四方法各加 `@PreAuthorize("isAuthenticated()")`；`/login` 无注解；类**不加**类级注解；javadoc 注明双身份语义）
- Test: `forge-distributions/forge-demo-app/src/test/java/io/github/luckybearbear/forge/demo/AdminControllerAuthorityPinTest.java`（新建）

**Interfaces:**
- Consumes: `ForgeSecurityProperties.permitAll()`（豁免交叉核对）；spring `ClassPathScanningCandidateComponentProvider`（metadata 级扫描，不实例化）
- Produces: 钉子测试 `AdminControllerAuthorityPinTest`（后续任何新平台控制器的防漏锚）；豁免常量清单 `EXEMPT = [(AuthAdminController, "login")]` 单条

- [ ] **Step 1: 写钉子失败测试**——三条断言：①扫 `io.github.luckybearbear.forge` 下全部 `**.controller.admin` 包的 `@RestController` 类，每个类或其每个端点方法（`@RequestMapping` 系注解的 public 方法）带 `@PreAuthorize`（豁免=EXEMPT 单条）；②类级与方法级 `@PreAuthorize` 双声明即断言失败；③EXEMPT 条目的路径（`/auth/login`）必须出现在 `ForgeSecurityProperties` 的 permitAll 默认清单匹配的 `/admin-api` 前缀路径中。先红（加固注解不存在）。

- [ ] **Step 2: 写链测试翻转（红）**——`SecurityStarterIntegrationTest` 新语义断言先改：MEMBER token 打 `/admin-api/probe/dict` 期望 200（现断言 403 → 红）。

- [ ] **Step 3: 实现**——链规则一行放宽 + 4 控制器注解（清单见 Files）。

- [ ] **Step 4: 平台 403 断言**——tenant 服务既有集成测试补一例：MEMBER token 打 `/admin-api/tenants` → 403（FORGE-0403，类级 PLATFORM 生效）。

- [ ] **Step 5: 验证**——`mvnw -pl forge-starters/forge-security-starter,forge-services/forge-service-tenant,forge-distributions/forge-demo-app -am test` 全绿（钉子/链/403 三面）。

- [ ] **Step 6: Commit** `feat(security): admin-api 链门槛放宽为 authenticated + 平台面显式加固与钉子防漏（租户身份前置）`

### Task 2: 登录分流（可选 tenantCode）

**Files:**
- Modify: `forge-services/forge-service-identity/src/main/java/io/github/luckybearbear/forge/service/identity/app/AdminLoginRequest.java`（加第三字段 `String tenantCode`，可空无校验注解，javadoc 注明空=平台路径）
- Modify: `forge-services/forge-service-identity/src/main/java/io/github/luckybearbear/forge/service/identity/app/AuthService.java`（`adminLogin` 分流）
- Test: `forge-services/forge-service-identity/src/test/java/.../AuthServiceTest`（既有单测类追加；无则新建）

**Interfaces:**
- Consumes: `appLogin(AppLoginRequest)`（既有全语义：租户校验/恒时/权限集）；`constantTimeVerified`
- Produces: `adminLogin(AdminLoginRequest)` 新语义——`tenantCode` 非空白 → 等价 `appLogin(new AppLoginRequest(tenantCode, username, password))`（MEMBER token）；空 → 现平台路径（PLATFORM token）。**实现即一行委托分流，不改 appLogin**

- [ ] **Step 1: 写失败测试**——①`adminLogin(带 tenantCode+正确凭据)` 返回 MEMBER 形态（`tenantId` 非空、authorities 含租户业务码）；②同请求密码错误 → `IDENT_BAD_CREDENTIALS`（与平台分支同码同文案）；③未知租户码 → `TENANT-0404`、停用租户 → `TENANT-0423`（与 app 端同构可见，不掩蔽——spec §3.4 裁定）；④空 `tenantCode` 回归平台路径（既有用例不破）。先红（字段不存在编译失败即证）。

- [ ] **Step 2: 实现**——分流一行委托（Interfaces 所述）；恒时性结构性继承自 `constantTimeVerified`（两分支各恰一次 bcrypt，不新增比较路径）。

- [ ] **Step 3: 验证**——`mvnw -pl forge-services/forge-service-identity -am test` 全绿。

- [ ] **Step 4: Commit** `feat(identity): admin 登录分流——可选租户编码走 MEMBER 全语义（凭据防枚举双分支同构）`

### Task 3: 改密分流 + MeResponse.username

**Files:**
- Modify: `forge-services/forge-service-identity/src/main/java/io/github/luckybearbear/forge/service/identity/app/AuthService.java`（`changeAdminPassword` 按 `ForgeAuthentication.getUserType()` 分流；`currentUser()` 回填 username）
- Modify: `forge-services/forge-service-identity/src/main/java/io/github/luckybearbear/forge/service/identity/app/MeResponse.java`（record 加第五字段 `String username`）
- Modify: `forge-web/packages/shared/src/types.ts`（`MeResponse` +`username: string | null`）
- Modify: `forge-web/apps/admin/src/layouts/Layout.vue:24`（`account` computed 改 `userStore.me?.username ?? '-'`）
- Test: identity 单测类追加；`forge-web/apps/admin/src/__tests__/` 布局显示名用例（并入既有相关 spec 或新建 `layoutAccount.spec.ts`）

**Interfaces:**
- Consumes: `UserPasswordChanged(String tenantId, String userId, Instant occurredAt)`（既有契约与吊销监听器）；`UserService.requireStrongPassword`；`DUMMY_PASSWORD_HASH` 恒时垫底
- Produces: `MeResponse(userId, tenantId, userType, authorities, username)`——PLATFORM 回 platform_admin.username、MEMBER 回 identity user.username（`findById` 判别式下命中本租户行）、未命中 null；MEMBER 改密：恒时校验（未命中对 DUMMY 比较）→ `requireStrongPassword` → 更新 hash → `UserPasswordChanged(tenantId, userId, now)`（旧 token 全吊销→重登语义）

- [ ] **Step 1: 写失败测试**——①MEMBER token 改密：旧密码错 → `IDENT_BAD_CREDENTIALS`；成功路径 → 密码更新 + 发布 `UserPasswordChanged(tenantId, userId)`（captured 事件断言 tenantId/userId）；②新密码弱 → `IDENT-0400`；③`currentUser()`：PLATFORM 与 MEMBER 两形态 username 回填正确、主体不存在 username=null；④前端 Layout 用例：`me.username` 渲染。先红。

- [ ] **Step 2: 实现**——分流（PLATFORM=现逻辑原样；MEMBER=Interfaces 所述）；`MeResponse` 加字段与两处查表回填；前端 types + Layout 一行。

- [ ] **Step 3: 验证**——`mvnw -pl forge-services/forge-service-identity -am test` 全绿；`pnpm --filter @forge/admin lint test` 全绿。

- [ ] **Step 4: Commit** `feat(identity/web): 改密按 userType 分流（MEMBER 吊销联动）+ MeResponse.username 贯通显示名`

### Task 4: 前端登录页租户编码框

**Files:**
- Modify: `forge-web/packages/shared/src/types.ts`（`LoginRequest` +`tenantCode?: string`）
- Modify: `forge-web/apps/admin/src/views/login/index.vue`（表单加可选"租户编码"输入，placeholder 注明平台管理员留空；提交 payload 带不带该字段的差别）
- Test: `forge-web/apps/admin/src/__tests__/login.spec.ts`（既有文件追加）

**Interfaces:**
- Consumes: `login(data: LoginRequest)`（`post('/auth/login')` 不变——后端 Task 2 已分流）
- Produces: 登录页双形态——填了租户编码 → payload 含 `tenantCode`；空 → payload 不含该键（非空串）

- [ ] **Step 1: 写失败测试**——mock `login`：①填租户编码提交 → 断言 payload `{tenantCode:'t1',username,password}`；②留空提交 → payload 无 `tenantCode` 键；③表单校验不因可选字段缺省而阻塞。先红。

- [ ] **Step 2: 实现**——types 加可选字段 + 页面输入框与 payload 组装。

- [ ] **Step 3: 验证**——`pnpm --filter @forge/web-shared test` 与 `pnpm --filter @forge/admin lint test build` 全绿。

- [ ] **Step 4: Commit** `feat(admin): 登录页可选租户编码（平台管理员留空，双身份入口）`

### Task 5: 阶段一全栈集成验收

**Files:**
- Test: `forge-distributions/forge-demo-app/src/test/java/io/github/luckybearbear/forge/demo/DemoAuthFlowIntegrationTest.java`（追加双身份用例）

**Interfaces:**
- Consumes: Task 1-4 全部产出；demo seed 的租户管理员（mfg-admin 等，`TenantInitializationService` ADMIN 角色）

- [ ] **Step 1: 写失败用例**——`tenantIdentityEntersAdminConsole()`：①带 tenantCode 经 `/admin-api/auth/login` 登录租户管理员 → token；②`/admin-api/auth/me` → MEMBER + tenantId + 业务 authorities + username；③`/admin-api/auth/menus`（2026-12-12 裁定修正，原"不含 tenant:manage"系对 seed 全量授权面的错误假设）：mfg-admin 树 contains 授权面 MENU 集（dashboard/sys-dir/tenant:manage/role:manage）且不含非 MENU 型授权码（mold:create 等）+ mold-viewer（仅 mold:read）空树负例；④MEMBER token 打 `/admin-api/tenants` → 403；⑤平台管理员（原路径登录）回归：`/me` PLATFORM + username、菜单含平台页；⑥MEMBER 自助改密 `/admin-api/auth/password` → 200 且旧 token 401。先红（③⑤部分依赖 Task 3）。

- [ ] **Step 2: 验证**——`mvnw verify`（JAVA_HOME 照 Global Constraints）全绿 0F/0E——阶段一完成门。

- [ ] **Step 3: Commit** `test(demo): 双身份全栈集成验收（租户进管理台六断言）`

### Task 6-10: 阶段二——v2 页面复活（执行冻结计划）

以下五个任务**逐字执行** `docs/superpowers/plans/2026-12-11-exchange-web-components.md` 的对应任务原文（Files/Interfaces/Steps/提交信息全按冻结文本），仅叠加本节差异：

| 本计划 | 冻结任务 | 叠加差异 |
|---|---|---|
| Task 6 | 冻结 Task 1（ExcelUploadGuard + ExchangeAdminController） | 集成断言改为**真实 token 形态**：MEMBER+业务码经 `/admin-api` 面（链已 authenticated，`@PreAuthorize` 业务码直接生效）——不再依赖 addFilters=false 模拟形态；Step 5 集成用例补 PLATFORM token 打业务端点 → 403（业务码不含 PLATFORM 豁免，spec §5 显式拒绝） |
| Task 7 | 冻结 Task 2（MoldAdminController + keyword 分页） | 原文无差异 |
| Task 8 | 冻结 Task 3（菜单/权限 seed + 存量 ADMIN 回填） | `exchange:task:view` UPDATE 显式带 **`type='MENU'`**（Review Focus 5；`role:manage` 先例实际含 SET type='MENU'，冻结文本漏写）；JDBC 断言追加 type=MENU |
| Task 9 | 冻结 Task 7（任务中心页） | 原文无差异（shared API/组件已入库） |
| Task 10 | 冻结 Task 8（模具管理页 + SEED_COMPONENTS） | 原文无差异 |

每任务提交信息照冻结原文；评审照 SDD 惯例（Critical/Important 清零）。

### Task 11: 全仓验收 + README 双身份手检段

**Files:**
- Modify: `forge-distributions/forge-demo-app/README.md`（手检流补管理台段：平台管理员原路径登录→平台页回归；租户管理员带租户编码登录→模具管理→导入导出全链路→任务中心；已知限制一条：平台管理员点业务菜单=空数据，租户业务页面请用租户身份登录）

- [ ] **Step 1: 全仓验证**——`mvnw verify`（JAVA_HOME 照 Global Constraints）0F/0E；`forge-web/` 下 `pnpm lint / test / build` 三连全绿。

- [ ] **Step 2: 手检流（本地 compose demo）**——照 README 新增段双身份完整走一遍；存量租户（持久卷）验证回填后菜单可见。

- [ ] **Step 3: Commit** `docs(demo): README 双身份手检流（管理台租户登录 + 引入引出全链路）`

---

## Self-Review

- **Spec coverage**: §3.1（Task 1 链）、§3.2/§3.3（Task 1 加固+钉子）、§3.4（Task 2）、§3.5（Task 3）、§3.6（Task 3/4 前端）、§3.7（Task 1/2/3/5 测试面）、§4 六差异点（Task 6/8 显式列出，其余原文无差异）、§6 评审输入五条（Review Focus 与任务断言对齐）。
- **Step scan**: 每步单一动作；阶段二引用冻结原文避免转写。
- **Type consistency**: `AdminLoginRequest(tenantCode)`/`MeResponse(username)`/`LoginRequest.tenantCode?` 三处命名一致；豁免常量 EXEMPT 单条贯穿钉子。
- **Review Focus**: 五条各有钉子（Task 1×3、Task 2、Task 8）。
- **Proportion**: 阶段一以签名/断言为主；阶段二薄引用。
