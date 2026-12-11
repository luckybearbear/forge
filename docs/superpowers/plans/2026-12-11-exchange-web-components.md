# Excel 引入引出前端组件 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:subagent-driven-development。TDD，每任务一提交，评审后进下一任务。

**Goal:** admin 前端接入 exchange 全链路——通用引入引出组件 + 任务中心页 + mold 页首接入；后端补 admin 侧 8 端点薄控制器与 mold 分页列表端点 + 菜单/权限 seed 与存量授权回填。

**Architecture:** 后端薄委托既有 app 服务（零业务逻辑分叉，上传守卫抽共享单源）；前端 API/类型进 `@forge/web-shared`（两端共享 DTO 契约）、Vue 组件与页面进 `@forge/admin`，菜单字典驱动动态路由。

**Tech Stack:** Spring Boot 4（MockMvc 集成真容器）/ Vue 3 + Element Plus + pinia + vitest + pnpm workspace。

**Spec:** `docs/superpowers/specs/2026-12-11-exchange-web-components-design.md`

## 修订记录（2026-12-11 裁定：范围回缩）

Task 1 实施期发现 admin 面身份模型冲突（链级 `PLATFORM` 门槛 + admin grant 恒 `[PLATFORM]`/无租户 + PLATFORM token 无租户上下文碰判别式数据——详见 spec §8）。决策人裁定**范围回缩**：

- **本期执行**：Task 4（shared API/DTO）、Task 5（useTaskPolling/downloadFile）、Task 6（三组件）、Task 9（收尾，步骤已改）。
- **裁缓 v2**（待"租户身份进管理台"独立裁定，任务文本冻结保留勿执行）：Task 1、2、3、7、8。
- 对已开工 Task 1 的处置：**丢弃**本计划产生的未提交改动（`ExcelUploadGuard` 及其测试、`ExchangeAppController` 的守卫抽取改动——无 admin 控制器则双端单源无意义，回退原状）；派发前既有未提交改动（`DemoExchangeFlowIntegrationTest`/`AbstractIntegrationTest` 的 @DirtiesContext 调整）**非本计划范围，保持原样不动**。

## Global Constraints

- 后端：`${revision}` 版本、无 Lombok、conventional + 中文提交、单任务单提交；JDK 25 路径 `.superpowers/sdd/2026-11-18-p3-priority/jdk25-path.txt`（JAVA_HOME）
- 后端测试全容器化（`AbstractIntegrationTest`，无 Docker 自动 skip）；全仓 `mvnw verify` 基线（excel 终审 316 用例）不回归
- 前端：`forge-web/` pnpm workspace；Node 22 PATH 前缀便携安装（web-foundation Ruling，`D:\devloper\soft\`）；基线不回归（shared 21 / admin 56 用例）；`pnpm lint / test / build` 全绿
- **Long→String 契约**：后端全局 `JacksonLongToStringModule`——所有 `long` 字段 JSON 里是字符串。前端 DTO 的 `processedRows/successRows/errorRows` 一律 `string` 类型
- 菜单合一模型：MENU 行的 `code` 即权限码（唯一索引 `uk_auth_permission_code` 禁止同码两行）；DIR/MENU 行落页面所属域的迁移，`exchange:task:view` 补菜单列落 authorization 域（照 `role:manage` UPDATE 先例）
- 权限语义：v-permission 是任一命中；**组件内双码用 `checkPermission` 两次（与逻辑）**——后端建任务是功能级+模型级双查，缺一必 403
- 迁移版本号用 `V20261211xxxx` 前缀；Flyway 一次性变更规则（不动已应用脚本）

## Review Focus

1. **双码缺失组合**：只持平台码（或只持模型码）的用户——按钮必须隐藏而非露出必 403 的入口。钉子：Task 6 权限四象限单测。
2. **Content-Disposition 两形态**：后端 `ContentDisposition.attachment().filename(..., UTF_8)` 产生 `filename*=UTF-8''...` 与部分代理降级 `filename="..."`。期望：中文文件名正确还原。钉子：Task 5 `contentDispositionFilename` 两形态单测。
3. **轮询泄漏**：弹窗关闭/页面离开后定时器须停，否则后台持续打 `GET /tasks/{id}`。钉子：Task 5 卸载停轮询单测。
4. **存量租户授权缺口**【裁缓 v2，随 Task 3】：compose `forge-pgdata` 持久卷下，租户创建时快照授权的存量 ADMIN 角色迁移后须能看到新菜单（回填幂等，`WHERE NOT EXISTS`）。钉子：Task 3 JDBC 断言全量 ADMIN 角色持四码。
5. **admin 端 415 宏拒绝不回归**【裁缓 v2，随 Task 1】：扩展名白名单 + magic number 双守卫在 admin 端点同样生效（`.xlsm` 拒绝）。钉子：Task 1 集成断言。

---

### Task 1: ExcelUploadGuard 抽取 + ExchangeAdminController（admin 侧 8 端点）【裁缓 v2——勿执行】

**Files:**
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/controller/ExcelUploadGuard.java`
- Modify: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/controller/app/ExchangeAppController.java`（`requireExcelMagic` 方法体改调守卫，私有方法删除）
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/controller/admin/ExchangeAdminController.java`
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/exchange/ExchangeFlowIntegrationTest.java`（追加 admin 路径用例）
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/service/exchange/controller/admin/ExchangeAdminControllerTest.java`

**Interfaces:**
- Consumes: `ExchangeTaskService`/`ExchangeFileService`/`ExchangeModelRegistry`/`ExchangeAuthorityChecker`/`TaskExecutor`（签名见 `ExchangeAppController` 构造器与既有调用）
- Produces: `ExcelUploadGuard.requireExcelMagic(byte[] content, String filename)`（静态，非白名单抛 `EXCH_FILE_REJECTED` `.withHttpStatus(415)`）；`controller/admin/ExchangeAdminController`——URL 与 app 侧逐字同形（`/exchange` 根下同 8 端点），双端前缀由包名 `controller.admin.` 自动映射 `/admin-api`

- [ ] **Step 1: 写守卫单源失败测试**——新建 `ExcelUploadGuardTest`（放 `controller` 包 test 下）：三条断言照搬 app 控制器 javadoc 语义——`.xlsx` zip 魔数过 / `.xls` OLE2（`D0 CF 11 E0`）过 / `.xlsm`（zip 魔数+宏扩展名）与无魔数 `.xlsx` 抛 `BusinessException` 415。先红（类不存在）。

- [ ] **Step 2: 实现 `ExcelUploadGuard`**——把 `ExchangeAppController.requireExcelMagic`/`filenameOf`（本步只需前者）逐字迁为静态方法；app 控制器改调守卫。

- [ ] **Step 3: 写 admin 控制器单测（红）**——`ExchangeAdminControllerTest` 照 `ExchangeAppControllerTest` 骨架（mock 五依赖 + 真实例 `ExchangeAuthorityChecker` + SecurityContext 填 `ForgeAuthentication`）：钉①类级 `exchange:task:view` 缺失 → `AccessDeniedException` 先于任务查询；②取消/下载的模型级单查方向解析同 app 侧语义；③导入端点调 `ExcelUploadGuard.requireExcelMagic`（对 `.xlsm` 内容抛 415 且 `files.store` 不被调）。

- [ ] **Step 4: 实现 `ExchangeAdminController`**——8 端点签名/注解/委托逐字对照 `ExchangeAppController`（类级 `@PreAuthorize("hasAuthority('exchange:task:view')")` + imports/exports 方法级覆盖），javadoc 注明"app 侧镜像，语义漂移以 app 侧为准、测试钉死"。

- [ ] **Step 5: 集成断言**——`ExchangeFlowIntegrationTest` 新增 `@Test adminApiEndpointsMirrorApp()`：复用既有 xlsx 夹具与 asUser helper，走 `/admin-api/exchange/...` 全链路——models → template（200，Content-Disposition 含 `attachment`）→ multipart imports 建任务 → 轮询终态 → GET tasks 列表含该任务 → 下载产物 200；另断言 `.xlsm` 名义上传 `/admin-api/exchange/imports` → 415（Review Focus 5）。

- [ ] **Step 6: 验证**——`mvnw -pl forge-services/forge-service-exchange -am test`（ JAVA_HOME 照 Global Constraints）全绿。

- [ ] **Step 7: Commit** `feat(exchange): admin 侧 8 端点薄控制器 + 上传守卫单源抽取（双端同构）`

### Task 2: MoldAdminController（mold admin 分页列表）【裁缓 v2——勿执行】

**Files:**
- Modify: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/domain/MoldRepository.java`
- Create: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/controller/admin/MoldView.java`
- Create: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/controller/admin/MoldAdminController.java`
- Test: `forge-distributions/forge-demo-app/src/test/java/io/github/luckybearbear/forge/demo/DemoFlowIntegrationTest.java`（追加用例）

**Interfaces:**
- Consumes: `MoldRepository.pageBy(Pageable)`（既有，`order by m.moldNumber asc, m.id asc`）；权限夹具自建惯例（T15 Ruling：`auth_permission` 行测试自建，不依赖 seed）
- Produces: `GET /admin-api/molds?keyword=&page=&size=` → `Result<List<MoldView>>`；`record MoldView(String id, String moldNumber, String name, String specification, String status)`（status=枚举 name；id 本为 String UUID）；`MoldRepository.pageBy(String keyword, Pageable)`——keyword 可空（null/blank 不过滤），moldNumber/name 不分大小写 contains，定序 `moldNumber asc, m.id asc` 沿用

- [ ] **Step 1: 写仓储失败测试**——demo 集成测试新用例 `moldsAdminPage()`：造三个模具（moldNumber 前缀区分）→ `pageBy("关键词", PageRequest.of(0,20))` 只回匹配两行且定序正确；`pageBy(null, ...)` 回全量。

- [ ] **Step 2: 实现**——`@Query("select m from MoldJpaEntity m where (:keyword is null or lower(m.moldNumber) like lower(concat('%', :keyword, '%')) or lower(m.name) like lower(concat('%', :keyword, '%'))) order by m.moldNumber asc, m.id asc")`；服务层不新建（控制器直注 `MoldRepository`？——**不**：照 MoldController 经 `MoldService` 的模块内惯例，`MoldService` 加 `page(keyword, pageable)` 委托）

- [ ] **Step 3: 写控制器集成断言（并入同一用例）**——ADMIN authority 用户 `GET /admin-api/molds` 200（Result 壳 `code=OK`，data 含 MoldView 形状）；仅持 `mold:read` 的用户 403（`mold:list` 权限行测试夹具自建）。

- [ ] **Step 4: 验证**——`mvnw -pl forge-distributions/forge-demo-app -am test` 全绿。

- [ ] **Step 5: Commit** `feat(demo): mold admin 分页列表端点（keyword 过滤 + mold:list 权限）`

### Task 3: 菜单/权限 seed + 存量 ADMIN 授权回填【裁缓 v2——勿执行】

**Files:**
- Create: `forge-services/forge-service-authorization/src/main/resources/db/migration/V202612111000__menu_exchange_task.sql`
- Create: `forge-distributions/forge-demo-app/src/main/resources/db/migration/V202612111100__seed_mold_admin_menu.sql`
- Test: `forge-distributions/forge-demo-app/src/test/java/io/github/luckybearbear/forge/demo/DemoFlowIntegrationTest.java`（追加 JDBC 断言用例）

**Interfaces:**
- Consumes: 菜单合一模型列（`parent_id/path/component/icon/sort/visible`，`V202611190000`）；`perm-node-dir-sys`（系统管理 DIR，已存在）；`exchange:task:view` 行（`V202611191100`，id `perm-node-exch-task`）
- Produces: 菜单行——`模具管理` DIR（id `perm-node-mold-dir`，code `mold-dir`，path `/mold`，icon `Coin`，sort 50）+ MENU（id `perm-node-mold-list`，code `mold:list`，name `模具管理`，parent `perm-node-mold-dir`，path `/mold/list`，component `demo/mold/index`，icon `Grid`，sort 110）；`exchange:task:view` UPDATE 补 `path='/exchange/tasks'`、`component='exchange/task/index'`、`icon='Tickets'`、`parent_id='perm-node-dir-sys'`、`sort=130`；存量回填（所有 `code='ADMIN'` 且未持有的角色补 `mold-dir`/`mold:list`/`mold:import`/`mold:export` 四码的 `auth_role_permission` 行，`gen_random_uuid()::varchar` 生成 id，`WHERE NOT EXISTS` 幂等）

- [ ] **Step 1: 写失败 JDBC 断言**——demo 集成测试新用例 `seedMenuAndBackfillAdminGrants()`（`JdbcTemplate` 注入）：①`auth_permission` 中 `mold-dir`/`mold:list` 行存在且 MENU 行 component=`demo/mold/index`；②`exchange:task:view` 行 path=`/exchange/tasks`；③**每一条** `code='ADMIN'` 角色对四码均存在 `auth_role_permission` 行（join 计数断言）；④VIEWER 角色（seeder 建）不持 `mold:list`（窄权不自动扩张）。先红（迁移不存在）。

- [ ] **Step 2: 写两个迁移**——authorization 域 UPDATE 语句（照 `role:manage` 先例，`WHERE code='exchange:task:view' AND deleted=FALSE`）；demo 域 INSERT DIR+MENU 两行（列清单照 `V202611190000` 的 INSERT，`visible TRUE`）+ 回填 INSERT SELECT（见 Interfaces 的幂等谓词；join 限定 `p.deleted = FALSE AND r.deleted = FALSE`）。

- [ ] **Step 3: 验证**——Step 1 用例转绿；顺带断言 Flyway 全迁移链在既有集成测试启动路径无 checksum/序号冲突（`mvnw -pl forge-distributions/forge-demo-app -am test` 全绿即证）。

- [ ] **Step 4: Commit** `feat(auth/demo): 任务中心与模具管理菜单 seed + 存量 ADMIN 授权回填`

### Task 4: shared 层 exchange API 函数与 DTO 类型

**Files:**
- Modify: `forge-web/packages/shared/src/types.ts`
- Create: `forge-web/packages/shared/src/api/exchange.ts`
- Test: `forge-web/packages/shared/src/__tests__/exchange.spec.ts`

**Interfaces:**
- Consumes: `get/post/put/upload`（`src/index.ts`，签名已定）；`api/tenant.ts` 的函数组织范式
- Produces（后续任务的唯一消费面）:
  - 类型 `ExchangeModelSummary { key: string; name: string; type: 'IMPORT' | 'EXPORT' }`
  - 类型 `ExchangeTaskDTO { id: string; type: 'IMPORT' | 'EXPORT'; modelKey: string; status: 'PENDING' | 'RUNNING' | 'SUCCESS' | 'PARTIAL_SUCCESS' | 'FAILED' | 'CANCELED'; processedRows: string; successRows: string; errorRows: string; sourceFileId: string | null; errorReportFileId: string | null; resultFileId: string | null; errorMessage: string | null }`（计数三字段 string——Global Constraints 的 Long→String 契约，javadoc 注明）
  - 函数：`listModels(): Promise<ExchangeModelSummary[]>`；`createImport(file: File, modelKey: string): Promise<ExchangeTaskDTO>`（FormData：`file` + `modelKey`）；`createExport(modelKey: string): Promise<ExchangeTaskDTO>`；`listTasks(params: { type?: string; status?: string; page: number; size: number }): Promise<ExchangeTaskDTO[]>`；`getTask(id: string): Promise<ExchangeTaskDTO>`；`cancelTask(id: string): Promise<void>`；`templateUrl(modelKey: string): string`；`taskFileUrl(taskId: string, fileId: string): string`（后两者只拼 URL，下载走 `download()`）

- [ ] **Step 1: 写失败形状测试**——`exchange.spec.ts` 照 `service.spec.ts` 既有 mock 方式：钉每个函数的 URL/方法/参数形状（如 `createImport` 的 FormData 含 `file` 与 `modelKey` 两键；`listTasks` 以 params 发 query；`cancelTask` PUT `/exchange/tasks/{id}/cancel` 无 body）。

- [ ] **Step 2: 实现**——`api/exchange.ts` 照 `api/tenant.ts` 范式；`types.ts` 追加两接口 + `CreateExportRequest { modelKey: string }`；`index.ts` 无需改（`export * from './types'` 已覆盖，`api/*` 由既有出口方式对齐 tenant 同款——核查 `index.ts` 若按文件逐个 re-export 则补 `api/exchange`）。

- [ ] **Step 3: 验证**——`pnpm --filter @forge/web-shared test` 全绿（基线 21 + 新增）。

- [ ] **Step 4: Commit** `feat(web-shared): exchange 域 API 函数与 DTO 类型（Long→String 计数契约）`

### Task 5: useTaskPolling + downloadFile（admin 工具层）

**Files:**
- Create: `forge-web/apps/admin/src/components/exchange/useTaskPolling.ts`
- Create: `forge-web/apps/admin/src/components/exchange/downloadFile.ts`
- Test: `forge-web/apps/admin/src/__tests__/useTaskPolling.spec.ts`
- Test: `forge-web/apps/admin/src/__tests__/downloadFile.spec.ts`

**Interfaces:**
- Consumes: Task 4 的 `getTask`/`templateUrl`/`taskFileUrl`；shared `download()`
- Produces:
  - `useTaskPolling(fetchTask: (id: string) => Promise<ExchangeTaskDTO>, intervalMs = 2000)` → `{ task: Ref<ExchangeTaskDTO | null>, start(id: string): void, stop(): void }`——`start` 立即拉一次，此后每 intervalMs 重拉；状态进入 `SUCCESS/PARTIAL_SUCCESS/FAILED/CANCELED` 即停；`onScopeDispose` 自动 `stop`
  - `contentDispositionFilename(header: string | undefined): string | null`——`filename*=UTF-8''<percent-encoded>` 优先（decodeURIComponent），回落带引号 `filename="..."`，均无返回 null
  - `saveDownload(url: string): Promise<void>`——`download(url)` → `contentDispositionFilename(response.headers['content-disposition'])`（回落 `'下载文件'`）→ `URL.createObjectURL` + `<a download>` 触发 → `revokeObjectURL`

- [ ] **Step 1: 写失败测试**——`useTaskPolling.spec.ts`（`vi.useFakeTimers`）：start 后立即拉取一次；`advanceTimersByTime(2000)` 恰好第二次；mock 返回终态后 advance 不再触发；`unmount` 组件后 advance 不再触发（Review Focus 3）。`downloadFile.spec.ts`：`contentDispositionFilename` 三形态（filename* 优先、filename 回落、undefined→null，中文 percent-encoded 还原）；`saveDownload` stub `URL.createObjectURL/revokeObjectURL` + `HTMLAnchorElement.prototype.click`，断言 a.download=解析名且 click 被调。

- [ ] **Step 2: 实现**——两个文件，签名照 Interfaces。

- [ ] **Step 3: 验证**——`pnpm --filter @forge/admin test` 全绿（基线 56 + 新增）。

- [ ] **Step 4: Commit** `feat(admin): 任务轮询 composable + 文件下载工具（Content-Disposition 解析）`

### Task 6: 引入引出三组件

**Files:**
- Create: `forge-web/apps/admin/src/components/exchange/ImportExportActions.vue`
- Create: `forge-web/apps/admin/src/components/exchange/ImportDialog.vue`
- Create: `forge-web/apps/admin/src/components/exchange/TaskProgressDialog.vue`
- Test: `forge-web/apps/admin/src/__tests__/exchangeComponents.spec.ts`

**Interfaces:**
- Consumes: Task 4 API 函数、Task 5 工具、`checkPermission`（`@/store/permission`，既有）
- Produces:
  - `ImportExportActions` props `{ modelKey: string; importAuthority: string; exportAuthority: string }`，事件 `imported(task: ExchangeTaskDTO)`——三按钮可见性**逐按钮双码与**（`checkPermission([...]) &&` 两次）：模板钮 `exchange:task:view ∧ 模板模型导入侧码（importAuthority）`、导入钮 `exchange:import ∧ importAuthority`、导出钮 `exchange:export ∧ exportAuthority`；模板钮点击 `saveDownload(templateUrl(modelKey))`；导入钮开 ImportDialog；导出钮 `createExport(modelKey)` → emit `imported`（命名沿用同一事件承载"任务已创建"）
  - `ImportDialog` props `{ modelKey?: string }`，事件 `created(task)`——modelKey 缺省时 `listModels()` 过滤 `type==='IMPORT'` 下拉选择；`el-upload` 手动模式（`:auto-upload="false"`、`:limit="1"`、`accept=".xlsx,.xls"`）+ 确认钮 `createImport(file, modelKey)` → emit `created` → 父级关本弹窗开进度弹窗
  - `TaskProgressDialog` props `{ initial: ExchangeTaskDTO }`，`v-model` 可见性——挂载即 `useTaskPolling(getTask).start(initial.id)`；渲染：状态 tag（SUCCESS/PARTIAL_SUCCESS=success、FAILED/CANCELED=danger/info、进行中=warning + 行数计数 `已处理 N 行（成功 S / 失败 E）`，N/S/E 取 `Number(task.processedRows)` 等）；终态按非空 fileId 渲染下载钮——`sourceFileId`→源文件、`errorReportFileId`→错误报告、`resultFileId`→导出文件，点击 `saveDownload(taskFileUrl(task.id, fileId))`；FAILED 另示 `errorMessage`

- [ ] **Step 1: 写失败测试**——`exchangeComponents.spec.ts`（mock `@forge/web-shared` 全部消费函数 + mock `@/store/permission` 的 `checkPermission`）：①ImportExportActions 权限四象限——双码齐→三按钮在；缺任一→对应按钮不在（Review Focus 1）；②导出钮点击 → `createExport` 被调且 emit `imported`；③ImportDialog 选模型+挂文件+确认 → `createImport` FormData 被调 → emit `created`；④TaskProgressDialog 三态——initial RUNNING 时 advance 后显示计数、SUCCESS 渲染三个下载钮（按 fileId 非空）、FAILED 渲染 errorMessage 且无下载钮（错误报告 null 形态）、终态后 `getTask` 不再被调。

- [ ] **Step 2: 实现三组件**——签名照 Interfaces；样式从简（ElDialog/ElButton/ElTag/ElTable 不引入新依赖）。

- [ ] **Step 3: 验证**——`pnpm --filter @forge/admin test` 全绿；`pnpm --filter @forge/admin lint` 零告警。

- [ ] **Step 4: Commit** `feat(admin): 引入引出三组件（按钮组/导入弹窗/任务进度弹窗，逐按钮双码与）`

### Task 7: 引入引出任务中心页【裁缓 v2——勿执行】

**Files:**
- Create: `forge-web/apps/admin/src/views/exchange/task/index.vue`
- Test: `forge-web/apps/admin/src/__tests__/taskPage.spec.ts`

**Interfaces:**
- Consumes: Task 4 `listTasks/cancelTask/saveDownload 所需 url 拼装`、Task 5 `contentDispositionFilename`（页内下载经 `download()`+保存，与 Task 5 同款逻辑复用 `saveDownload`）；`TaskProgressDialog`（Task 6，行点击查看进度——可选，最简实现可只留页内刷新）；tenant 页 `index.vue` 的查询/重置/表格范式
- Produces: 路由组件（菜单 seed 已指 `exchange/task/index`）——type/status 下拉过滤 + 分页（仅上/下一页 + 页大小，无 total——后端裸数组契约）+ 行内取消（`ElMessageBox.confirm` → `cancelTask`，409 时拦截器已 toast）+ 三文件下载钮（fileId 非空才渲染）+ **列表轮询**：当前页存在 PENDING/RUNNING 行时每 2s 重拉当前页，否则停（`onScopeDispose` 清理）

- [ ] **Step 1: 写失败测试**——`taskPage.spec.ts`（mock api）：①挂载拉 `listTasks({page:0,size:20})` 渲染行；②type 过滤点击以 `{type:'IMPORT'}` 重拉；③含 RUNNING 行时 fake timers advance → 二次 `listTasks`；全终态 → 不再拉；④取消 confirm mock 为 true → `cancelTask(id)` 被调并重拉。

- [ ] **Step 2: 实现页面**——照 tenant 页代码组织（script setup + reactive 查询态 + applied 态分离）。

- [ ] **Step 3: 验证**——`pnpm --filter @forge/admin lint test` 全绿。

- [ ] **Step 4: Commit** `feat(admin): 引入引出任务中心页（过滤/分页/取消/下载/进行中轮询）`

### Task 8: 模具管理页 + seed 视图钉子扩展【裁缓 v2——勿执行】

**Files:**
- Create: `forge-web/apps/admin/src/views/demo/mold/index.vue`
- Modify: `forge-web/apps/admin/src/__tests__/viewsRegistry.spec.ts`（`SEED_COMPONENTS` 追加 `'exchange/task/index'`、`'demo/mold/index'`）
- Test: `forge-web/apps/admin/src/__tests__/moldPage.spec.ts`

**Interfaces:**
- Consumes: Task 2 的 `GET /admin-api/molds`（**shared 侧需补 `listMolds(params: { keyword?: string; page: number; size: number }): Promise<MoldView[]>` 与 `MoldView` 类型——落 `api/exchange.ts` 旁新建 `api/mold.ts` 或并入 exchange.ts（demo 域，命名 `api/mold.ts`）**）、Task 6 `ImportExportActions`（`modelKey='mold'`、`importAuthority='mold:import'`、`exportAuthority='mold:export'`）
- Produces: 路由组件（菜单 seed 已指 `demo/mold/index`）——keyword 输入（moldNumber/name）+ 分页 + `el-table` 列 `moldNumber/name/specification/status` + 页头右侧 `ImportExportActions`

- [ ] **Step 1: 写失败测试**——`moldPage.spec.ts`（mock api）：①挂载拉 `listMolds({page:0,size:20})` 渲染列；②keyword 输入+查询以 `{keyword:'M-1'}` 重拉；③`ImportExportActions` 存在且 props 值正确。
  同步先改 `viewsRegistry.spec.ts` 常量（+2 串）——先红（视图文件不存在）。

- [ ] **Step 2: 实现**——`api/mold.ts` + `MoldView` 类型（`{ id: string; moldNumber: string; name: string; specification: string | null; status: string }`）+ 页面；`viewsRegistry` 转绿。

- [ ] **Step 3: 验证**——`pnpm --filter @forge/admin lint test` 全绿。

- [ ] **Step 4: Commit** `feat(admin): 模具管理页（列表+引入引出入口）+ seed 视图钉子扩展`

### Task 9: 全仓验收（修订后收尾）

**Files:** 无（纯验证；README UI 段随 Task 7/8 裁缓取消）

- [ ] **Step 1: 全仓后端验证**——`mvnw verify`（JAVA_HOME 照 Global Constraints）BUILD SUCCESS 0F/0E（316 基线不回归；本计划后端零改动，即证工作区干净）。

- [ ] **Step 2: 前端全验证**——`forge-web/` 下 `pnpm lint`、`pnpm test`、`pnpm build` 三连全绿（shared 21 + admin 56 基线 + Task 4-6 新增）。

- [ ] **Step 3: 提交状态核查**——`git status` 干净（裁缓任务不产生残留；派发前既有改动原样保留）。

- [ ] **Step 4: Commit**——若 Task 4-6 各自已提交则本任务无提交；仅在有收尾性零星修正时单条 `chore(web): exchange-web-components 范围回缩收尾验证`。

---

## Self-Review

- **Spec coverage**: §3 前端结构（Task 4-8 逐文件对应）；§4.1（Task 1）；§4.2（Task 2）；§4.3（Task 3）；§5 测试策略各行均有归属任务；README 手检段（Task 9）。§3 的"`SEED_COMPONENTS` 手工镜像"落在 Task 8。
- **Step scan**: 每步单一动作；组件内部布局/文案留给实现者（Interfaces 已钉数据流与事件）。
- **Type consistency**: `ExchangeTaskDTO` 计数 `string` 贯穿 Task 4/5/6/7；`imported(task)` 事件命名 Task 6 内部一致；`pageBy(keyword, pageable)` Task 2 内一致。
- **Review Focus**: 五条各有钉子（Task 6/5/5/3/1）。
- **Proportion**: 计划以签名/断言为主，无组件模板转写。
