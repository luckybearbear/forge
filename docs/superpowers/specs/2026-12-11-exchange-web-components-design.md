# Excel 引入引出前端组件（admin 接入 exchange 全链路 + mold 页面首接入）设计规格

| 项 | 值 |
|---|---|
| 日期 | 2026-12-11 |
| 状态 | 已确认（2026-12-11 修订：**范围回缩**，见 §8 修订记录） |
| 决策人 | luckybearbear |
| 阶段 | Phase 3 切片（excel 后端 spec §2"前端组件下期"的兑现 + web 基座之上的首个业务页面） |
| 前置 | ① excel-import-export 全链路已合入 main（8 端点 / `/app-api/exchange/**`、平台级权限 `exchange:import/export/task:view` 与模型级 `mold:import/export` 已种子、compose RustFS 就绪）；② forge-web 基座已交付（登录/动态路由/v-permission/`@forge/web-shared` 请求层含 blob `download` 占位） |

---

## 1. 背景与目标

Excel 引入引出的后端引擎与任务中心已交付并在 demo 冒烟验证，但用户侧没有任何入口——导入导出目前只有 README 里的 curl。本 spec 交付：

1. **通用引入引出前端组件**（admin）：下载模板 / 上传导入 / 发起导出 → 建任务 → 轮询进度 → 下载产物与错误报告，一次投资任何接入模块复用；
2. **任务中心页**：全量任务列表（过滤/轮询/取消/下载三文件），对应后端"页面关闭后用户仍有稳定入口找到产物"的闭环语义；
3. **mold 首接入**：模具管理页（列表 + 引入引出入口），mold 导入导出从冒烟变成真实可用功能；
4. **后端补齐**：exchange 8 端点补 admin 侧薄控制器（前缀断层，见 §3 决策①）；mold 分页列表端点（当前仅有 create/get/repairs）。

## 2. 决策表（会话内定案）

| 决策 | 定案 | 理由与代价 |
|---|---|---|
| 范围 | **A（完整接入）**：组件 + 任务中心页 + mold 列表页挂入口；**不做** mold 编辑/删除弹窗（那是 demo CRUD 样板的事，另立工作） | 组件是主角；mold 页只为让导入导出有真实入口，最小页面 |
| admin-api 断层 | **后端补 `ExchangeAdminController`**（`controller/admin`，8 端点薄委托既有 app 服务，零业务逻辑），admin 前端只走 `/admin-api` | 对齐 web 基座 baseURL 与"admin 前端只走 admin-api"的代理/安全惯例（yudao 双端同构）；代价：一个薄类 + 守卫逻辑抽取复用（§4.1） |
| API/类型落位 | DTO 类型 + API 函数进 `@forge/web-shared`（`src/api/exchange.ts` + `src/types.ts`）；Vue 组件进 admin `src/components/exchange/` | web 基座定案"两端共享仅 DTO 类型 + api-client 各端实现"（mobile 的 uni.request transport 另端实现）；组件不进 shared（shared 无 vue 依赖） |
| 进度展示 | **统一行数语义**：`已处理 N 行（成功 S / 失败 E）`，**不显示百分比**（导入无 total 是后端裁定不虚构；`ExchangeTaskView` 亦无 total 字段） | 诚实 UI 对齐后端语义；导出未来加 total 时再增强 |
| 轮询 | 仅 PENDING/RUNNING 时每 **2s** 轮询单任务 `GET /tasks/{id}`，终态即停；组件卸载/页面离开即停；无 WebSocket/SSE（v1 单体 + 轮询够用，与后端"前端轮询够用"裁定一致） | 简单可靠；代价：轮询间隙的进度延迟 ≤2s，观感可接受 |
| 文件下载 | 复用 shared `download()`（blob 透传已有分支）+ 从 `Content-Disposition` 解析文件名（后端 UTF-8 编码）→ `URL.createObjectURL` 触发保存；模板下载同款 GET blob | 基座已留占位，零新机制 |
| 上传 | `el-upload` 手动模式（`:http-request` 自定义 → shared 新增 `upload()` FormData POST multipart，文件 + modelKey） | 拦截器 Result 剥壳对 FormData POST 同样生效；上传成功即返回任务视图 |
| mold 页能力 | **列表 + 关键词过滤（编号/名称）+ 分页 + 引入引出按钮组**；无新增/编辑/删除 | spec §2 范围裁定；列表是导入导出可视性的最小配套 |
| 菜单归属 | 新增 DIR **"模具管理"**（`/mold`，icon `Coin`）承载 mold 页；任务中心 MENU 挂"系统管理"目录下（`/exchange/tasks`，`exchange/task/index`） | mold 是业务基础资料非系统管理；任务中心是平台能力 |
| mold 列表权限 | 新增 `mold:list`（BUTTON/API 型，mold 域迁移自种，与 mold:import/export 同迁移风格） | mold:read 语义是单查；列表端点独立权限码便于将来窄授权 |

## 3. 前端结构（forge-web）

```
packages/shared/src/
  api/exchange.ts            8 端点 API 函数（listModels/downloadTemplate URL/createImport/
                             createExport/listTasks/getTask/cancelTask/下载用 URL 拼装）
  types.ts                   +ExchangeModelSummary/ExchangeTaskDTO/CreateExportRequest
  index.ts                   upload/download 已就位（本特性零新增，直接消费）
apps/admin/src/
  components/exchange/
    ImportExportActions.vue  按钮组（下载模板/导入/导出）：props=modelKey+模型级权限码，
                             可见性=逐按钮双码**与**（指令任一命中语义上叠两码——后端建任务
                             是功能级+模型级双查，缺一必 403，露出必 403 的按钮即错误）：
                             导入钮 exchange:import ∧ 模型导入码；导出钮 exchange:export ∧
                             模型导出码；模板钮 exchange:task:view ∧ 模型导入码（模板导入侧
                             优先解析）。导入点击→ImportDialog，导出点击→直接建任务→
                             TaskProgressDialog
    ImportDialog.vue         模型下拉（GET /models 过滤 type=IMPORT，modelKey 预置时锁定）+
                             el-upload 手动上传 + 成功即转 TaskProgressDialog
    TaskProgressDialog.vue   单任务轮询视图：状态 tag/行数计数/终态后按任务视图挂的三个
                             fileId 渲染下载按钮（源文件/错误报告/导出产物——null 不渲染）+
                             失败展示 errorMessage
    useTaskPolling.ts        composable：taskId→ref(task) 2s 轮询，终态/卸载即停
    downloadFile.ts          blob→文件名解析→保存（三处下载共用）
  views/exchange/task/index.vue   任务中心页：ExchangeTaskTable（类型/状态过滤+分页+轮询
                             刷新+取消+下载）——表格逻辑内聚本页（弹窗用单任务轮询，不共用表格）
  views/demo/mold/index.vue       模具管理页：MoldTable + ImportExportActions(modelKey='mold')
```

**路由/菜单**：后端菜单字典驱动（动态路由），新增 seed 见 §4.3；`SEED_COMPONENTS` 手工镜像惯例延续（routerHelper 的 views glob 按新组件路径自动生效，无需前端登记表改动——viewsRegistry 测试如有枚举须同步）。

**类型契约注意**：id 一律 string（后端 Long→String 全局序列化 + `ExchangeTaskView` 字面 string）；分页响应是裸数组（无 total 字段——后端裁定前端轮询够用），任务中心页分页控件不显示总数，"上一页/下一页 + 当前页大小"语义。

## 4. 后端新增

### 4.1 ExchangeAdminController（forge-service-exchange，controller/admin）

- 8 端点与 app 侧一一对应：`GET /exchange/models`、`GET /exchange/models/{key}/template`、`POST /exchange/imports`、`POST /exchange/exports`、`GET /exchange/tasks`、`GET /exchange/tasks/{id}`、`PUT /exchange/tasks/{id}/cancel`、`GET /exchange/tasks/{id}/files/{fileId}`——全部薄委托 `ExchangeTaskService`/`ExchangeFileService`/`ExchangeModelRegistry`/`ExchangeAuthorityChecker`/`TaskExecutor`，视图/权限语义逐字同 app 侧（`@PreAuthorize` 分层照抄）。
- **守卫复用**：上传双守卫（扩展名白名单 + magic number）从 app 控制器 private 抽为包内共享（如 `controller/ExcelUploadGuard` 静态工具或服务层方法），两侧控制器共用——宏拒绝语义不因双端出现分叉。
- 测试：照 `ExchangeAppControllerTest` 样板补 admin 侧（模型/导入/导出/取消/下载/415 拒绝），全容器化惯例。

### 4.2 MoldAdminController（forge-demo-app，mold/controller/admin）

- `GET /molds`：分页列表（`page`/`size`/`keyword` 可选——moldNumber/name contains 匹配），`@PreAuthorize("hasAuthority('mold:list')")`，DTO（id/moldNumber/name/spec/location/时间戳，id 经全局 Long→String）；照 TenantAdminController 样板。
- 测试：demo 集成测试补分页/过滤/403 用例。

### 4.3 菜单与权限 seed（Flyway 一次性迁移）+ 存量授权回填

- **行形态（builder check 裁定）**：`mold:list` **一行兼任**——合一模型下 MENU 行的 code 即权限码（`tenant:manage` 先例），同码两行会撞 `uk_auth_permission_code` 唯一索引。落位分工：
  - **demo 域迁移**（照 `V202611191210` 风格）：`模具管理` DIR 行（code 如 `mold-dir`，path `/mold`，无 component）+ `模具管理` MENU 行（code `mold:list`，path `/mold/list`，component `demo/mold/index`，parent=DIR 行）——页面级物件随页面域走；
  - **authorization 域迁移**：`exchange:task:view` 既有 BUTTON 行 UPDATE 补菜单列（path `/exchange/tasks`，component `exchange/task/index`，parent=`perm-node-dir-sys`，icon/sort）——照 `role:manage` UPDATE 先例，既有授权关系不动、菜单列即生效。
- **存量授权回填（builder check 发现的缺口，裁定：回填而非 fresh-DB 假设）**：compose `forge-pgdata` 命名卷持久化，而 ADMIN 角色是 TenantCreatedListener 在租户创建那一刻的字典全量快照——存量租户迁移后拿不到新权限，菜单不可见、页面 403。demo 域迁移附带幂等回填：为既有 `ADMIN` 角色补 `mold:import`/`mold:export`/`mold:list`/DIR 行四码的 `auth_role_permission`（`WHERE NOT EXISTS` 幂等）；**VIEWER 窄权角色不动**（只读语义不因新功能自动扩张——与 `V202611191210` 当时未回填的先例一致性由本次一并补齐）。authorization 域 UPDATE 行无授权缺口（同一权限行加列）。
- 菜单名/路径/DIR code 是裁量项，确认后进 seed 即定案。

## 5. 测试策略

| 层 | 覆盖 |
|---|---|
| shared 单测 | downloadFile 文件名解析（RFC 5987 `filename*` 与 `filename` 两形态）；exchange API 函数 URL/参数形状（upload/download 已就位不重测） |
| admin 组件单测（vitest + jsdom + @vue/test-utils，mock api 层） | ImportExportActions 权限裁剪（双码与逻辑）；ImportDialog 选择/上传流转；TaskProgressDialog 三态渲染（轮询中/成功三下载按钮/失败 errorMessage）+ 终态停轮询；useTaskPolling 定时/清理；任务中心页过滤与取消 confirm；mold 页渲染与入口按钮 |
| 后端 admin 控制器集成 | 8 端点照 app 侧测试样板（真容器惯例），含 415/403/404/409 语义不回归 |
| MoldAdminController 集成 | 分页/keyword 过滤/权限拒绝 |
| 手检流 | HTTP 实证：登录→mold 页→下载模板→造错误行→导入→轮询 PARTIAL_SUCCESS→下载错误报告→导出→下载产物；任务中心页过滤/取消 |

前端验收：`pnpm lint / test / build` 全绿（52 基线 + 新增不回归）；后端 `mvnw verify` 全绿。

## 6. 非目标（明确排除）

mold 新增/编辑/删除 UI 与表单（demo CRUD 样板另立工作）；导出 filter 条件透传 UI（后端 `CreateExportRequest` 当前仅 modelKey，条件导出待后端契约扩展）；WebSocket/SSE 推送；站内消息通知（事件消费位预留）；移动端（uni）组件实现；OpenAPI 生成 types（Phase 3+ 候选）；多模型批量导出；任务导出 Excel 预览。

## 7. 风险与开放问题

| 项 | 处置 |
|---|---|
| admin 控制器与 app 控制器语义漂移 | 薄委托同服务 + 测试逐端点对齐；守卫抽共享单源 |
| `Content-Disposition` 文件名解析（RFC 5987 `filename*=` UTF-8） | downloadFile.ts 单测钉死两种形态（filename+filename*） |
| 分页无 total 的分页控件语义 | §3 已定案"上/下一页"语义；如观感差再议后端补 total（后端变更另走评审） |
| el-upload 手动模式与拦截器集成 | upload() 走同一 axios 实例，Result 剥壳/401 处理天然复用；组件测试钉形状 |
| 轮询组件多实例（弹窗+任务中心页同开） | 各自独立轮询单任务/列表，无共享状态；频率 2s×2 并发可接受（单体本地） |

## 8. 修订记录（2026-12-11 实施期裁定）

实施 Task 1 时实施 worker 上报方案级冲突，经核实成立：**管理台身份模型与租户业务页面错位**——

1. `/admin-api/**` 安全链门槛 `hasAuthority("PLATFORM")`（ForgeSecurityAutoConfiguration:99），而 admin 登录 grant 恒为 `[PLATFORM]`、`tenantId=null`（AuthService:155）——admin 控制器挂业务码 `@PreAuthorize` 后，租户 MEMBER token 过不了链门槛、PLATFORM token 过不了业务码，**8 端点任何 token 都调不通**；
2. PLATFORM token 无租户上下文，碰 `@TenantId` 判别式的租户业务数据（exchange_task/mold）解析到平台租户 "0"——列表恒空、写入被拒；
3. 根因：mold 页/任务中心页是**租户业务页面**，而管理台当前只有平台管理员身份（"租户身份进管理台"属认证策略扩展位，Phase 3+ 预告范围）。

**裁定（决策人 luckybearbear，2026-12-11）：范围回缩**——

- **本期交付**：§1 交付项 1 的组件资产部分——shared 层 exchange API 与 DTO 类型、`useTaskPolling`/`downloadFile` 工具、三组件（ImportExportActions/ImportDialog/TaskProgressDialog）及其单测（双码与裁剪逻辑保留：为租户身份将来复用预留，PLATFORM 主体下按 checkPermission 超级语义恒可见）；
- **裁缓至"租户身份进管理台"裁定后**（v2）：exchange/mold admin 侧控制器、mold 分页端点、菜单/权限 seed 与存量回填、任务中心页、模具管理页、README UI 手检段；
- §3 落位设计、§4 后端设计整节**冻结保留**（v2 直接复用，不再重新设计）；§4.3 的回填缺口结论同样随节保留。
