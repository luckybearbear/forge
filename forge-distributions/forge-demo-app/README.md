# forge-demo-app

可运行 Demo：mold + maintenance 双业务模块，演示契约同步查询（MoldQueryService）+ 领域事件
（MoldRepairRequested：@ApplicationModuleListener 事务提交后异步投递 + event_publication 持久化）
+ Modulith 边界强制 + 连库多租户（JPA 判别式隔离、审计、乐观锁、软删除、Flyway）
+ **认证全链路（Task 8：四服务 tenant/identity/organization/authorization + security/cache/audit
三 starter 首次同台组装）**——登录 token 驱动的租户上下文、方法级权限（@PreAuthorize）、
权限快照缓存、访问/错误审计日志 + **引入引出（Task 16/17：Excel 导入导出任务中心首接入
mold 域）**——模板/上传/异步任务/错误报告/产物下载全链路。

## 连库运行（PostgreSQL + Redis）

连接默认 `jdbc:postgresql://localhost:5432/forge_demo`，凭据默认 `forge`/`forge`（与根 compose 的
postgres 服务三元组一致），以环境变量覆盖：`FORGE_DB_URL` / `FORGE_DB_USERNAME` /
`FORGE_DB_PASSWORD`。业务表由 Flyway（`db/migration`，demo 自身 + 四服务/审计 starter jar 内迁移）
初始化；`event_publication`（Modulith 事件登记表）由 `spring.modulith.events.jdbc.schema-initialization.enabled=true`
自动建表；JPA `ddl-auto=validate` 仅校验映射、不建表。**Redis 必备**（security 的 token 存储 +
authorization 的权限快照缓存），连接走 Boot 缺省 `localhost:6379`——Windows 本机该端口常是服务版
Redis（带密码，供其他项目使用，勿停），连 **compose** 的 redis 用 `SPRING_DATA_REDIS_PORT=16379`
（无密码）；异地部署经 `spring.data.redis.host/port` 覆盖。

本地基础设施二选一：

1. compose（含 Redis，认证链依赖）：仓库根 `docker compose --profile infra up -d`
   （PG 5432 / Redis 宿主 16379，库 forge / 用户 forge / 密码 forge），再补建 demo 库后启动
   （默认凭据即 forge/forge，无需再传 FORGE_DB_USERNAME/FORGE_DB_PASSWORD）：

   ```bash
   docker exec -it $(docker ps -qf name=postgres) psql -U forge -d forge \
     -c "CREATE DATABASE forge_demo"
   JAVA_HOME=<jdk25> SPRING_DATA_REDIS_PORT=16379 ./mvnw -pl forge-distributions/forge-demo-app -am spring-boot:run
   ```

2. 常驻 PostgreSQL（本机已占 5432 的实例）：建独立库 `forge_demo` 后以环境变量指向，
   例如（仅示例，勿写入任何配置文件）：
   `FORGE_DB_URL=jdbc:postgresql://localhost:5432/forge_demo FORGE_DB_USERNAME=postgres FORGE_DB_PASSWORD=change-me`
   （`postgres`/`change-me` 替换为本机实例真实凭据；真实凭据不进版本库）

## 认证体验流（Task 8）

1. **种子数据**：以 `demo` profile 启动即铺底（`SPRING_PROFILES_ACTIVE=demo`，测试上下文用 `test`
   同一份；`DemoDataSeeder` 经服务 API 创建，幂等可重启）：

   | 租户 | 编码 | 用户 | 口令 | 角色 |
   |------|------|------|------|------|
   | 精密制造 | t-mfg | mfg-admin | Admin@123 | ADMIN（全权限） |
   | 模具车间 | t-mold | mold-admin | Admin@123 | ADMIN（全权限） |
   | 模具车间 | t-mold | mold-viewer | Viewer@123 | VIEWER（仅 mold:read） |

2. **登录**：`POST /app-api/auth/login`，体 `{"tenantCode":"t-mfg","username":"mfg-admin",
   "password":"Admin@123"}` → `data.token`。
3. **Swagger**：打开 `/swagger-ui/index.html` → 右上 **Authorize** → 值填 `Bearer <token>`
   （注意携带 `Bearer ` 前缀）。
4. **业务端点**：`POST /app-api/molds`（需 mold:create）→ `GET /app-api/molds/{id}`（mold:read）→
   `POST /app-api/molds/{id}/repairs`（mold:repair）→ `GET /app-api/maintenances?moldId={id}`
   （maint:read）。mold-viewer 登录后 POST → 403 FORGE-0403（方法级权限）。
   组织面：`GET /app-api/org-units/tree` 等三控制器类级门禁 `org:manage`（mold-viewer 403，ADMIN 有）。
   管理：`GET/PUT /app-api/roles/**`（需 role:manage，ADMIN 有）。

> **权限快照语义**：权限集在登录时冻结进 TokenGrant——给角色加/减权限后**旧 token 不变**
> （越权依旧 403），**重新登录**即取新集（authorization 侧快照缓存已被写路径显式 evict）。
> token 内权限刷新机制属 Phase 3。双租户互不可见、登出吊销、审计落表、org 面门禁、ADMIN
> `/app-api/auth/menus` 全量菜单树（菜单切片 Task 1，快照 authorities 直取）等十场景验收见
> `DemoAuthFlowIntegrationTest`（Testcontainers 真实 PG/Redis 全 HTTP 链）。

> **OSIV 关闭**（application.yaml `spring.jpa.open-in-view=false`）：OSIV 请求级会话在租户上下文
> 填充前开启（判别式解析为平台租户 "0"，租户表恒查空），Boot 4 + Hibernate 7.4 实证 identity
> 登录链的 REQUIRES_NEW 不足以恢复判别式 → 恒 IDENT-0401；demo 实体无跨层懒加载，关闭无副作用。

## 引入引出体验（Task 16/17：Excel 导入导出全链路）

模具域首接入引入引出（`MoldImportModel`/`MoldExportModel`，key=`mold`）：模板下载 → 上传导入
（异步任务 + 行校验 + 错误报告）→ 轮询终态 → 下载产物，全链路走 `/app-api/exchange/**`。
权限：功能级 `exchange:import`/`exchange:export` + 模型级 `mold:import`/`mold:export`
（ADMIN 字典全量含之，种子账号 mfg-admin/mold-admin 均可用；VIEWER 无）。
未带 token → 401 FORGE-0401；带 token 缺权限 → 403 FORGE-0403。

以下 `$TOKEN` 取自认证体验流的登录（`data.token`），demo 起在 8080：

1. **下载导入模板**（即时生成：样式 + 状态列下拉"在用/维修中/退役"；文件以 `50 4B` 魔数开头）：

   ```bash
   curl -s -o mold-template.xlsx -H "Authorization: Bearer $TOKEN" \
     http://localhost:8080/app-api/exchange/models/mold/template
   ```

2. **构造导入文件**：按模板列头（模具编码/名称/规格/状态）填行——名称留空或状态填非下拉值的
   行进错误报告（模板校验：@NotBlank/@Size），合法行走 UPSERT 入库（按模具编码合并）。
   示例两行：`M-001,冒烟模具,两腔,在用`（成功）+ `M-002,,一腔,在用`（名称空白 → 错误行）。

3. **上传导入**（multipart；非 xlsx/xls 魔数 415 EXCH-0415，模型未注册 400 EXCH-0400）：

   ```bash
   curl -s -H "Authorization: Bearer $TOKEN" \
     -F "file=@molds.xlsx;type=application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" \
     -F "modelKey=mold" \
     http://localhost:8080/app-api/exchange/imports
   ```

   → `data.id` 即任务 id（初始 `data.status=PENDING`，异步执行）。

4. **轮询任务至终态**（PENDING/RUNNING → SUCCESS / PARTIAL_SUCCESS / FAILED / CANCELED）：

   ```bash
   curl -s -H "Authorization: Bearer $TOKEN" \
     http://localhost:8080/app-api/exchange/tasks/{taskId}
   ```

   示例文件 → `PARTIAL_SUCCESS`（成功 1 / 错误 1），`data.errorReportFileId` 非空。
   导出对照：`POST /app-api/exchange/exports` 体 `{"modelKey":"mold"}` → 终态 SUCCESS 后
   `data.resultFileId` 经同一下载端点取产物。注：经 `POST /app-api/molds` 注册的模具
   `mold_number` 为空（回填策略），导出包含这些行但编码列为空。

5. **下载错误报告/产物**（fileId 须归属该任务，否则 404 EXCH-0404）：

   ```bash
   curl -s -O -J -H "Authorization: Bearer $TOKEN" \
     http://localhost:8080/app-api/exchange/tasks/{taskId}/files/{fileId}
   ```

   错误报告 xlsx 含错误行明细与原因列；其他端点：`GET /app-api/exchange/models`（可用模型
   列表）、`GET /app-api/exchange/tasks?type=&status=&page=&size=`（分页）、
   `PUT /app-api/exchange/tasks/{id}/cancel`（协作式取消）。

**存储后端**：demo 默认 `forge.storage.type=local`（本地文件系统，根目录
`forge.storage.local.base-dir`，默认 `${java.io.tmpdir}/forge-storage`），不依赖任何 S3 容器。
切 S3 兼容对象存储（compose 的 rustfs 服务，或 MinIO / 云 OSS / COS 等 S3 兼容端点）：

```yaml
forge:
  storage:
    type: s3
    s3:
      endpoint: http://localhost:9000
      access-key: forge
      secret-key: forge123456
      bucket: forge-exchange
```

（path-style 默认 `true` 适配 RustFS/MinIO，无须写；阿里 OSS/腾讯 COS 等云端点设
`forge.storage.s3.path-style=false`；启动时 bucket 不存在自动创建，已持有视为幂等成功。
compose rustfs 凭据即上面的 forge/forge123456。）

全链路冒烟（Testcontainers 真实 PG/Redis + HTTP）见 `DemoExchangeFlowIntegrationTest`；
服务级 8 端点全覆盖见 forge-service-exchange 的 `ExchangeFlowIntegrationTest`。

## 管理台双身份手检（tenant-admin-console-identity：租户进管理台）

前置：按上文起好 compose 基础设施（PG/Redis）与 demo（8080，`SPRING_PROFILES_ACTIVE=demo` +
`SPRING_DATA_REDIS_PORT=16379` 铺种子——连 compose 的 redis，避开本机服务版 6379），另开终端起
管理台前端（dev 代理 `/admin-api` → 8080，同源转发无须 CORS）：

```bash
cd forge-web && pnpm install && pnpm --filter @forge/admin dev   # http://localhost:5173
```

1. **平台管理员原路径登录**：`/login` 只填用户名/口令（identity 种子 `admin`/`admin123`，
   **租户编码留空**）→ 平台页回归（`/me` 返回 PLATFORM；菜单为平台面）。
2. **租户管理员登录**：同一登录页租户编码填 `t-mfg`，`mfg-admin`/`Admin@123` → 进入后
   菜单可见：仪表盘、系统管理（角色/租户）、任务中心（`/exchange/tasks`）、模具管理
   （`/mold/list`）。
3. **模具管理 → 引入引出全链路**：模具管理页列表 + 页头三钮（下载模板/导入/导出）——
   下载模板得 xlsx；按模板列头填行后导入（任务创建、组件内进度弹窗轮询至终态）；发起
   导出并经任务中心/进度弹窗下载产物。
4. **任务中心**：按类型/状态过滤、分页、进行中行自动轮询推进至终态、终态行下载产物、
   PENDING/RUNNING 行可取消。
5. **存量租户回填**（compose `forge-pgdata` 持久卷场景）：迁移前创建的存量租户经 Flyway
   增量（V202612111000/V202612111100）+ 存量 ADMIN 授权回填后，**重新登录**即见任务中心
   与模具管理菜单——权限快照在登录时冻结（见「认证体验流」快照语义），旧 token 不含
   新码，回填后必须重登才生效。

> **已知限制**：平台管理员点业务菜单（模具管理/任务中心）为空数据、业务操作 403——
> 租户业务页面请用租户身份登录（PLATFORM 主体不持业务权限码；业务数据按租户判别式
> 隔离，平台租户视角恒空）。

## 多租户与事件恢复（Task 11）

- 实体 extends `AbstractTenantEntity`：`@TenantId` 判别式过滤——A/B 租户互不可见、平台视角恒空，
  `DemoTenantIsolationIntegrationTest` 于 Testcontainers 真实 PG 验收（含 event_publication COMPLETED
  与物理 tenant_id 断言）；认证链下的双租户隔离经真实 token 验收（DemoAuthFlowIntegrationTest 场景 3）。
- `MoldRepairRequested` 契约事件携带 `tenantId`（Phase 2a breaking 变更）：异步监听线程不继承 TTL
  上下文，监听器入口显式恢复 / finally 清理（spec §6.1）；业务落库方法 `REQUIRES_NEW` 自开事务——
  判别式租户在 Hibernate 会话开启时解析，须确保会话在租户恢复后开启（listener 隐式事务在方法体
  之前开 session，实证见 MaintenanceService#createFromEvent 注释）。
- Phase 1 偏差（同步 @EventListener 降级）已关闭：恢复 `@ApplicationModuleListener`
  （事务提交后异步投递 + 登记表完成标记 + 失败重投，spec §10）。

## 模块边界

`ModulithBoundaryTest`（`ApplicationModules.of(ForgeDemoApplication.class).verify()`）守护：
maintenance 禁止 import `io.github.luckybearbear.forge.demo.mold.**` 内部类型，跨模块只走
forge-contract-mold 契约（DTO / 事件 / 查询接口 / 错误码）；controller 迁入 `controller/app`
子包仍在模块内，verify 保持绿。四服务在根包外（io.github.luckybearbear.forge.service.*），
不影响模块划分；`DemoDataSeeder`/`ForgeDemoApplication` 栖身主包根级（Modulith 把根包每个直接
子包视为模块——config/ 子包会成为第三模块，实证裁定）。

> 注：verify() 基于 ArchUnit 字节码分析，**未被使用的 import 不留字节码痕迹**，不会被检出；
> 只有真实的类型引用（字段/参数/调用）才会触发 Violation。手工负向验证时需构造真实引用。
