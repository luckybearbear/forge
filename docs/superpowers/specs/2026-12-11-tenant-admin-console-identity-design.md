# 租户身份进管理台（admin-api 认证策略扩展 + v2 页面复活）设计规格

| 项 | 值 |
|---|---|
| 日期 | 2026-12-11 |
| 状态 | 已确认（会话内决策逐项定案；待评审合入） |
| 决策人 | luckybearbear |
| 阶段 | Phase 3 切片（安全核心改造 + excel-web-components 裁缓页面兑现） |
| 前置 | exchange-web-components 本期交付（组件/shared API 已入库）；其 spec §3/§4 冻结设计直接复用 |

---

## 1. 背景与目标

excel-web-components 实施期裁定范围回缩，根因是**管理台身份模型与租户业务页面错位**：`/admin-api/**` 链门槛 `hasAuthority("PLATFORM")` + 平台管理员 grant 恒 `[PLATFORM]`/无租户，租户业务页面（模具管理/任务中心）没有任何合法身份可达。本 spec 兑现：

1. **租户用户可登录管理台**：MEMBER token（带 tenantId 与业务 authorities）经 admin-api 面 Access 租户业务页面，判别式数据自然可见；
2. **平台面显式收敛**：链门槛放宽后，存量平台控制器逐个显式加固 + 架构钉子测试防漏——安全不降级；
3. **v2 页面复活**：exchange/mold admin 控制器、菜单 seed 与存量回填、任务中心页、模具管理页按冻结设计落地。

## 2. 决策表（会话内定案）

| 决策 | 定案 | 理由与代价 |
|---|---|---|
| 链门槛模型 | **方案 X**：`/admin-api/**` 从 `hasAuthority("PLATFORM")` 放宽为 `authenticated()`；存量平台控制器显式 `@PreAuthorize` 加固 + 架构钉子测试防漏 | 显式、可审计、与既有方法安全惯例（mold/exchange 业务码）同构；代价：4 控制器加固 + 1 钉子测试 |
| 备选否决 | Y（链上按路径前缀双规则）——路径清单隐性漂移，新平台域漏登记=裸奔（危险方向）；Z（租户 grant 追加管理台准入伪 authority）——grant 混非业务语义且业务面照样要业务码，双机制叠加 | 见正文 §3 |
| 范围 | **合并**：一个 spec 两阶段——阶段一身份改造，阶段二复活冻结的 Task 1/2/3/7/8 | 因果链完整一次终审；阶段一先行独立可交付 |
| 登录形态 | `/admin-api/auth/login` 请求体加**可选 `tenantCode`**：非空→租户登录全语义（复用 appLogin：租户校验/恒时比较/权限集装配，MEMBER token）；空→现平台路径。前端登录页加可选"租户编码"框（平台管理员留空） | 单端点单表单；恒时/防枚举路径天然共用；app 端登录流程零改动 |
| 改密分流 | `/admin-api/auth/password` 按 token `userType` 分流：PLATFORM→现逻辑；MEMBER→identity 租户用户（恒时校验 + `requireStrongPassword` + `UserPasswordChanged(tenantId, userId)` 吊销联动，复用契约事件） | MEMBER 自助改密通道是新增能力（app 端只有管理式 `PUT /users/{id}/password`）；吊销联动复用既有监听器 |
| 菜单/动态路由 | **零改动**：`/menus` 可见性 `PLATFORM 超级 OR code∈authorities` 天然分流——租户用户只见授权 MENU，平台管理员超级全见 | 合一模型既有设计直接受益 |
| 平台管理员看业务页面 | **已知限制接受**：PLATFORM 超级全见菜单→点开租户业务页=空数据（判别式解析租户 "0"），v1 不做跨租户视角，README 注明"租户业务页面请用租户身份登录" | 数据空观感可接受；跨租户视角（@TenantIgnore/native）列 v2+ 非目标 |
| MeResponse | **+`username` 字段**（identity 查表回填，平台管理员与租户用户都回）——前端 Layout 显示名，顺带清掉 web-foundation 遗留 Minor（`me.userId 充账号显示`） | 契约加字段向后兼容；小改动大体验 |
| 前端范围 | 登录页（可选租户编码框）+ Layout 显示名（username）；WHITE_LIST/401 跳转/守卫零改动 | `/auth/login` 子串白名单已覆盖 admin-api 登录；authorities 快照机制通用 |

## 3. 阶段一：身份改造

### 3.1 安全链（forge-security-starter）

- `ForgeSecurityAutoConfiguration.forgeSecurityFilterChain`：`requestMatchers("/admin-api/**").hasAuthority("PLATFORM")` → `requestMatchers("/admin-api/**").authenticated()`；javadoc 同步（"平台面收敛由控制器显式注解 + 钉子测试承担"，Task 6 评审 Important-2 的历史裁定标注修订）。
- `permitAll` 清单不变（两个 login 早已在列）；`/app-api/**` 语义不变（本就 authenticated）。

### 3.2 平台面显式加固（4 存量控制器）

| 控制器 | 加固方式 |
|---|---|
| `TenantAdminController` / `TenantPackageAdminController`（service-tenant）/ `PermissionAdminController`（service-authorization） | **类级** `@PreAuthorize("hasAuthority('PLATFORM')")` |
| `AuthAdminController`（service-identity） | **方法级**双身份端点——`/me`、`/menus`、`/password`、`/logout` 挂 `@PreAuthorize("isAuthenticated()")`（显式声明，钉子闭合），`/login` 无注解（permitAll 豁免） |

精确清单：三个纯平台控制器类级 PLATFORM；`AuthAdminController` 无类级注解、四端点显式 `isAuthenticated()`、login 豁免（§3.3）。

### 3.3 架构钉子（防漏机制，本设计的安全锚）

demo-app 新增测试（全装配 classpath 唯一齐全处）：classpath 扫描 `io.github.luckybearbear.forge.**.controller.admin` 包全部 `@RestController` 类，逐类断言三条：

1. **类或每个端点方法带 `@PreAuthorize` 注解**（任意表达式——含 `isAuthenticated()`；豁免白名单仅 `AuthAdminController.login`，钉死在常量清单）；
2. **类级+方法级双声明即失败**：spring-security 7 的方法级注解是**覆盖**类级（`PreAuthorizeExpressionAttributeRegistry` 单注解解析，方法优先、类级仅回退——非 AND），双声明者大概率误以为在收窄、实为把 PLATFORM 守卫**替换**成宽表达式——钉子直接红，逼显式意图；
3. 豁免常量清单与 `ForgeSecurityProperties.permitAll` 登录路径交叉核对（防豁免漂移）。

新增平台控制器忘挂注解 / 误双声明 → 测试红。

### 3.4 登录分流（service-identity）

- `AdminLoginRequest` 加可选 `tenantCode`（record 加字段，`null`/空白=平台路径）。
- `AuthService.adminLogin`：`tenantCode` 非空 → 复用 `appLogin` 全路径（租户校验 TENANT-0404/0423、恒时比较、`UserPermissionsQuery` 权限集装配、MEMBER grant 含 tenantId）；空 → 现平台路径不变。
- **错误口径（builder check 裁定）**：租户存在性/停用错误（TENANT-0404/0423）在管理台**与 app 端同构可见，不做掩蔽**——租户码非秘密（全体租户员工登录都要用），且 `/app-api/auth/login` 公开端点已存在同构探测面，admin 侧掩蔽无安全增益反添错误翻译复杂度；防枚举只针对**凭据**（用户名/密码错误恒同码同文案 IDENT_BAD_CREDENTIALS）。
- TTL/滑动续期/`TenantDisabled` 全租户吊销（`revokeByTenantId`）语义不变——MEMBER token 自动被租户停用联动覆盖。

### 3.5 改密分流与 MeResponse 扩展（service-identity）

- `changeAdminPassword` 重构为按 `ForgeAuthentication.userType()` 分流：`PLATFORM`→现逻辑；`MEMBER`→`IdentityUserRepository` 定位（恒时同路线，未命中对 DUMMY hash 比较）→ `requireStrongPassword` → 更新 hash → `UserPasswordChanged(tenantId, userId, now)`（既有监听器 `revokeByUserId` 吊销，改密后重登语义一致）。
- `MeResponse` 加 `username`：PLATFORM 回 platform_admin.username；MEMBER 回 identity user.username（查表回填，找不到时 null——防御）。

### 3.6 前端（forge-web）

- 登录页：用户名/密码上方加可选"租户编码"输入（placeholder 注明平台管理员留空）；`loginByTenant` 与平台登录共用 `/admin-api/auth/login`（请求体带不带 `tenantCode` 的差别）。
- Layout 显示名改用 `me.username`（store 扩展）；其余（守卫/指令/动态路由）零改动。
- vitest：登录页双形态提交（带/不带 tenantCode）、Layout 显示名。

### 3.7 阶段一测试面

| 层 | 覆盖 |
|---|---|
| security-starter 集成 | 链放宽后：MEMBER token 过 `/admin-api` authenticated 门；平台控制器无 PLATFORM → 403（FORGE-0403）；login permitAll 不受影响 |
| identity 单测 | adminLogin 双分支（恒时路径两分支均一次 bcrypt）；改密双分支；MeResponse.username 双源 |
| demo 钉子 | §3.3 架构扫描测试 |
| demo 全栈 | 租户管理员经 admin-api 登录 → /me（MEMBER+业务 authorities）→ /menus 只见授权菜单；平台管理员照旧回归 |
| 前端 | 登录页/布局 vitest；`pnpm lint/test/build` 全绿 |

## 4. 阶段二：v2 页面复活（复用冻结设计，差异点列出）

冻结来源：`docs/superpowers/specs/2026-12-11-exchange-web-components-design.md` §3（前端结构）/§4（后端 admin 控制器与 seed）/计划 Task 1/2/3/7/8 原文。阶段二照原文执行，仅以下差异：

1. **@PreAuthorize 业务码直接生效**：链已 `authenticated()`，`ExchangeAdminController`（8 端点，守卫抽共享）与 `MoldAdminController`（`mold:list`）按冻结原文挂业务码——无需任何链调整；
2. **守卫抽取**照原文（`ExcelUploadGuard` 双端单源）；集成断言按真实 token 形态（MEMBER+业务码）而非 addFilters=false 的模拟形态——上期 worker 指出的断言失真顺带修正；
3. **菜单 seed 与存量回填**照冻结原文（`mold:list` 一行兼任 MENU、`exchange:task:view` UPDATE 补菜单列、存量 ADMIN 角色四码回填）——一处补正（builder check 发现）：`exchange:task:view` 的 UPDATE 须显式带 **`type='MENU'` 翻转**（`visibleMenus` 只认 type=MENU，漏翻=菜单对所有人不可见且无测试红；`role:manage` 先例实际包含 SET type='MENU'，冻结文本漏写）；
4. **任务中心页/模具管理页**照冻结原文（shared API/组件已入库，Task 7/8 只做页面与 SEED_COMPONENTS 钉子）；
5. **README 手检流**补管理台路径：平台管理员登录→平台页照旧；租户管理员登录（带租户编码）→模具管理→导入导出全链路；
6. 新增已知限制记录：平台管理员点业务菜单=空数据（§2 已裁定）。

## 5. 非目标（明确排除）

平台管理员跨租户数据视角（@TenantIgnore/native + 租户选择器，v2+）；OIDC/SSO（认证策略扩展位另一议题）；密码策略变更；app 端登录流程任何改动；租户内多身份切换 UI；`/menus` 可见性模型改动；PLATFORM authority 的业务码豁免（显式拒绝——PLATFORM 无租户上下文，业务数据对其无意义）；移动端。

## 6. 安全评审输入（评审面清单）

1. **放宽影响面**：`authenticated()` 后租户 MEMBER token 理论可达 `/admin-api/**` 全部端点——收敛证据=§3.2 加固清单 + §3.3 钉子测试；评审须独立复核钉子扫描的包覆盖完整性（含未来新服务）；
2. **恒时路径**：adminLogin/改密双分支各执行恰一次等代价 bcrypt——评审独立验证；
3. **防枚举**：凭据错误（用户名/密码）双分支恒同码同文案（IDENT_BAD_CREDENTIALS）；租户存在性/停用错误与 app 端同构可见（§3.4 裁定，不属枚举防护面）；
4. **吊销联动**：改密（双分支）/租户停用（`revokeByTenantId`）/登出对 MEMBER token 全部生效；
5. **注解覆盖语义**（builder check 字节码实证，spring-security 7.1.2）：方法级 `@PreAuthorize` **覆盖**类级（单注解解析，非 AND）——AuthAdminController 不挂类级的结论在两种语义下都成立，但 javadoc/台账须按 override 语义落笔；双声明陷阱由 §3.3 钉子第 2 条拦（评审核对钉子实现）；

## 7. 风险与开放问题

| 项 | 处置 |
|---|---|
| 新服务/新平台控制器漏挂注解 | 钉子测试扫描全部 `controller.admin` 包（demo 全装配 classpath）；新服务接入 demo 即被扫到 |
| `MeResponse` 加字段的消费方兼容 | 加字段向后兼容；shared types 同步 |
| 阶段二回填与 39c6d2d 基线 | 无交集（该提交是 platform-test 测试基建） |
| 租户用户无任何业务权限时的登录 | 可登录（MEMBER token，authorities 空）→ 菜单空、页面 403——可接受，无需特殊处理 |
| 方法安全 override 语义的文档 | §6 评审点 5 已按字节码实证定稿（方法覆盖类级，非 AND）；双声明陷阱由钉子拦 |
