# Forge 开发约定（Agent 必读）

本文件是仓库级开发约定，任何 agent / 开发者在开始工作前必须阅读。与 SDD 台账（`.superpowers/sdd/<计划>/progress.md` 的"环境事实"段）冲突时以台账为准。

## 验证分层（最重要——不要全量跑测试）

- **任务级验证一律两段式**，不要用 `-pl <模块> -am test` 一步式（会把全部上游模块的测试——含 platform 层容器测试——重跑一遍；2026-12-12 实测 exchange 样本：一步式 213s，两段式 104~127s）：
  ```bash
  # 第一段：上游只编译安装，不跑测试（-T 1C 并行，实测 65s→42s）
  JAVA_HOME="D:/devloper/soft/jdk-25.0.5+8" ./mvnw -T 1C -pl <目标模块> -am -DskipTests install
  # 第二段：只测受影响模块
  JAVA_HOME="D:/devloper/soft/jdk-25.0.5+8" ./mvnw -pl <目标模块> test
  ```
- **全量 `./mvnw verify` 只在门禁跑**：阶段完成门、终审、收尾验收。任务级验证禁止跑全量。
- 基线不回归的口径按最近一次 SDD 台账记录（用例数随任务递增，不硬编码在本文件）。

## 已知环境陷阱（避坑）

- **JDK 25**：Maven 必须带 `JAVA_HOME="D:/devloper/soft/jdk-25.0.5+8"`（本机默认 JDK 非 25，enforcer 拒绝）。
- **demo 模块验证必须带 `-am`**：不带会从本地仓库解析陈旧 snapshot 构件 → 钉子/权限伪失败（鉴别特征：违例清单与历史同构）。
- **ECJ 错误存根**：IDE/JDT 会往 `target/classes`、`target/test-classes` 写编译错误存根类，致 Maven 增量编译误判 up-to-date 假绿——跑 Maven 前删这两目录强制真编译。
- **前端构建顺序**：admin build 消费 shared 的 dist 产物——`@forge/web-shared` 类型变更后须先 `pnpm --filter @forge/web-shared build` 再 build admin。
- **前端工具链**：`forge-web/` pnpm workspace；便携 Node 22 PATH 前缀（`D:\devloper\soft\`）。
- **集成测试全容器化**（Testcontainers PG/Redis/RustFS，无 Docker 自动 skip）。
- **本机 Redis 6379 是服务版（带密码，其他项目在用，勿停/勿占）**：compose redis 宿主映射已改 **16379**（容器内仍 6379）；宿主侧跑 demo 连 compose redis 加 `SPRING_DATA_REDIS_PORT=16379`（无密码），连本机服务版则给 `SPRING_DATA_REDIS_PASSWORD`（见 `docs/development/ide-setup.md` 速查表）。

## 仓库惯例

- `main` 直推、单任务单提交、conventional + 中文提交信息；行尾 LF（见 `.gitattributes`）。
- **Long→String 契约**：后端全局 Jackson 序列化 Long 为字符串——前端 DTO 的 long 字段一律 `string` 类型。
- **方法安全 override 语义**（spring-security 7）：方法级 `@PreAuthorize` **覆盖**类级（非 AND）——禁止类级+方法级双声明（demo 钉子测试会红）；新增 `controller.admin` 包控制器必须带显式 authority 注解（钉子扫描防漏）。
- **错误码复用纪律**：优先复用既有码（如凭据恒 `IDENT_BAD_CREDENTIALS`），新码须登记 `docs/standards/error-codes.md`。
- 菜单/权限：MENU 行的 `code` 即权限码（唯一索引禁止同码两行）；`visibleMenus` 只认 `type=MENU` 行——给既有 BUTTON 行补菜单列时必须同时 `SET type='MENU'`。

## 测试与评审

- TDD：先红后绿；测试与实现同一提交。
- 评审门：Critical/Important 清零才进下一任务；台账见 `.superpowers/sdd/<计划>/`。
- **评审验证分层触发式（2026-12-12 约定，防假绿不防效率）**：
  - **默认**：评审只重跑该任务**新增/修改的测试类**（`-Dtest=A,B` 配两段式环境）+ 通读实现者附在台账的完整验证日志 + 代码审查——不重跑模块级套件；
  - **触发式复跑**（满足其一才升级为模块级两段式甚至全量）：①发现 Critical/Important 需验证修复；②实现者报告有可疑信号（预期红却绿、验证日志缺失、命中上文环境陷阱特征）；③安全敏感任务（安全链/权限/钉子类）；④门禁与终审（本来就全量）；
  - **抽样校准**：普通任务按约 1/3 概率抽中做独立完整模块级复跑，保持对实现者自报结果的校准；
  - **底线**：实现者必须在台账附完整验证输出（缺日志即视为可疑信号触发复跑）；安全敏感任务的独立复跑不可省。
