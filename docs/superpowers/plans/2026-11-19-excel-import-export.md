# Excel 引入引出引擎 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 交付通用 Excel 引入引出能力：platform-excel 引擎 + storage/job 两个 starter + service-exchange 异步任务中心 + mold 首接入。

**Architecture:** 三层落位——纯技术引擎（forge-platform-excel，Fesod 流式读写 + Bean Validation）、实现装配层（forge-storage-starter / forge-job-starter）、业务通用服务（forge-service-exchange，异步任务表 + 虚拟线程执行器 + /app-api 路由）。业务模块经 platform-excel 的 SPI（ImportModel/ExportModel）声明列模型接入。

**Tech Stack:** JDK 25 · Spring Boot 4.1.2 · Spring Modulith 2.1.2 · Apache Fesod（org.apache.fesod:fesod-sheet 2.1.0-incubating，EasyExcel→FastExcel→Fesod 同构 API）· AWS SDK v2（S3/MinIO）· xxl-job-core 2.4.0（opt-in）

**Spec:** `docs/superpowers/specs/2026-11-19-excel-import-export-design.md`（计划据此展开，执行者须同时读 spec）

## Global Constraints

- **无 Lombok**：所有类手写构造器/访问器（工程铁律，代码示例均已按此风格给出）
- 包名根：`io.github.luckybearbear.forge`；平台 `…forge.platform.<模块>`、契约 `…forge.contract.<域>`（**扁平包，无子包**，照 contract-tenant）、服务 `…forge.service.<域>`
- 错误码正则 `^[A-Z][A-Z0-9]{1,9}-\d{4}$`，`ErrorCode`/`BusinessException`/`Result` 均在 `io.github.luckybearbear.forge.platform.core`
- Flyway：`V{yyyyMMddHHmm}__{snake_case}.sql`，jar 内 `db/migration`；已合入脚本禁改；时间戳必须晚于 main 现最新 `V202611190100`；表域前缀 `exchange_`，禁跨域物理 FK；软删列模式照抄 org 表（`deleted BOOLEAN NOT NULL DEFAULT FALSE` + partial index `WHERE deleted = FALSE`）
- JPA 实体继承 `AbstractTenantEntity`（io.github.luckybearbear.forge.platform.data），protected 无参构造 + 全参演化构造；枚举一律 `@Enumerated(EnumType.STRING)`
- 服务=自动配置库形态：`@AutoConfiguration` + `@ComponentScan(模块根包, AutoConfigurationExcludeFilter)` + `@EntityScan/@EnableJpaRepositories(domain 子包)` + `META-INF/spring/…AutoConfiguration.imports`，照抄 `OrganizationServiceAutoConfiguration`
- 租户上下文：`io.github.luckybearbear.forge.platform.security.TenantContextHolder`（setTenantId/getRequiredTenantId/clear；裸线程不继承 TTL，worker 必须显式 set → REQUIRES_NEW → finally clear）
- 控制器：`@RestController @RequestMapping("/xxx")`（双端前缀自动前插 /app-api），类级 `@PreAuthorize("hasAuthority('…')")`，薄层 + `Result.ok(...)`；服务 pom 只为注解引 `spring-security-core`
- 集成测试 extends `io.github.luckybearbear.forge.platform.test.AbstractIntegrationTest`（PG+Redis 容器 @ServiceConnection；无 Docker 自动 skip）
- 第三方版本经 forge-bom：`fesod.version=2.1.0-incubating`、`xxl-job.version=2.4.0`、`awssdk.version=2.31.35`（实施首日以 Maven Central 当期最新 2.x 核对后锁定）
- `./mvnw verify` 全绿是每个任务的硬出口；Modulith 边界测试断言 `containsExactlyInAnyOrder("mold", "maintenance")` 不得破坏（exchange 的 demo 代码全部放 `demo.mold` 包内，service-exchange 是 jar 外部包，二者均不新增 demo 模块）

---

### Task 1: 模块骨架与 BOM 版本入口

**Files:**
- Create: `forge-platform/forge-platform-excel/pom.xml`
- Create: `forge-contracts/forge-contract-exchange/pom.xml`
- Create: `forge-services/forge-service-exchange/pom.xml`
- Create: `forge-starters/forge-storage-starter/pom.xml`
- Create: `forge-starters/forge-job-starter/pom.xml`
- Modify: `forge-platform/pom.xml`（modules 加 forge-platform-excel）
- Modify: `forge-contracts/pom.xml`（modules 加 forge-contract-exchange）
- Modify: `forge-services/pom.xml`（modules 加 forge-service-exchange）
- Modify: `forge-starters/pom.xml`（modules 加 forge-storage-starter、forge-job-starter）
- Modify: `forge-bom/pom.xml`（properties 加 3 个版本；dependencyManagement 加 5 个模块坐标 + fesod-sheet + xxl-job-core + awssdk-bom import）

**Interfaces:**
- Produces: 5 个可编译空模块 + BOM 坐标（后续任务只加依赖不加坐标）

- [ ] **Step 1: 写 5 个模块 pom**（本任务全部模块暂无 src 内容，仅坐标）

`forge-platform/forge-platform-excel/pom.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>io.github.luckybearbear</groupId>
    <artifactId>forge-platform</artifactId>
    <version>${revision}</version>
  </parent>
  <artifactId>forge-platform-excel</artifactId>
  <name>Forge :: Platform :: Excel</name>
  <description>Excel 引入引出引擎：列模型注解 + 流式解析/写出 + 模板/错误报告生成（纯库，无 Web/JPA）。</description>
  <dependencies>
    <dependency><groupId>org.apache.fesod</groupId><artifactId>fesod-sheet</artifactId></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-platform-core</artifactId></dependency>
    <dependency><groupId>jakarta.validation</groupId><artifactId>jakarta.validation-api</artifactId></dependency>
    <!-- tests -->
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.hibernate.validator</groupId><artifactId>hibernate-validator</artifactId><scope>test</scope></dependency>
  </dependencies>
</project>
```

`forge-contracts/forge-contract-exchange/pom.xml`（照 contract-tenant：parent forge-contracts，仅依赖 platform-core）：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>io.github.luckybearbear</groupId>
    <artifactId>forge-contracts</artifactId>
    <version>${revision}</version>
  </parent>
  <artifactId>forge-contract-exchange</artifactId>
  <name>Forge :: Contract :: Exchange</name>
  <description>引入引出域契约：EXCH- 错误码 + ExchangeTaskCompleted 事件。</description>
  <dependencies>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-platform-core</artifactId></dependency>
    <!-- tests -->
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
  </dependencies>
</project>
```

`forge-services/forge-service-exchange/pom.xml`（依赖模板照 service-organization）：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>io.github.luckybearbear</groupId>
    <artifactId>forge-services</artifactId>
    <version>${revision}</version>
  </parent>
  <artifactId>forge-service-exchange</artifactId>
  <name>Forge :: Service :: Exchange</name>
  <description>引入引出任务中心：异步任务表/状态机/虚拟线程执行器/文件管理/权限（自动配置库形态）。</description>
  <dependencies>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-data-starter</artifactId></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-spring-boot-starter</artifactId></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-contract-exchange</artifactId></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-platform-excel</artifactId></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-storage-starter</artifactId></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-job-starter</artifactId></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-platform-core</artifactId></dependency>
    <!-- @PreAuthorize 注解编译所需（运行期由消费应用装配 security-starter 激活） -->
    <dependency><groupId>org.springframework.security</groupId><artifactId>spring-security-core</artifactId></dependency>
    <!-- 引擎校验器实现（Validator bean 装配用） -->
    <dependency><groupId>org.hibernate.validator</groupId><artifactId>hibernate-validator</artifactId></dependency>
    <!-- Modulith 事件发布（@ApplicationModuleListener 事件 API 在 events-api） -->
    <dependency><groupId>org.springframework.modulith</groupId><artifactId>spring-modulith-events-api</artifactId></dependency>
    <!-- tests -->
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-platform-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-platform-security</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.awaitility</groupId><artifactId>awaitility</artifactId><scope>test</scope></dependency>
  </dependencies>
</project>
```

`forge-starters/forge-storage-starter/pom.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>io.github.luckybearbear</groupId>
    <artifactId>forge-starters</artifactId>
    <version>${revision}</version>
  </parent>
  <artifactId>forge-storage-starter</artifactId>
  <name>Forge :: Starter :: Storage</name>
  <description>StorageClient 实现 + 装配：local（默认）/ minio（S3 兼容）按 forge.storage.type 切换。</description>
  <dependencies>
    <dependency><groupId>io.github.luckybearbear</groupId><artifactId>forge-platform-storage</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter</artifactId></dependency>
    <!-- S3 兼容客户端（MinIO/云 S3/OSS S3 端点） -->
    <dependency><groupId>software.amazon.awssdk</groupId><artifactId>s3</artifactId></dependency>
    <!-- tests -->
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.testcontainers</groupId><artifactId>testcontainers-junit-jupiter</artifactId><scope>test</scope></dependency>
  </dependencies>
</project>
```

`forge-starters/forge-job-starter/pom.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>io.github.luckybearbear</groupId>
    <artifactId>forge-starters</artifactId>
    <version>${revision}</version>
  </parent>
  <artifactId>forge-job-starter</artifactId>
  <name>Forge :: Starter :: Job</name>
  <description>调度底座（装配形态参考 yudao-spring-boot-starter-job）：@EnableScheduling 基线 + xxl-job 执行器 opt-in（forge.job.enabled 默认 false）。</description>
  <dependencies>
    <!-- xxl-job opt-in：仅 @ConditionalOnClass 探测与启用时装配所需 -->
    <dependency><groupId>com.xuxueli</groupId><artifactId>xxl-job-core</artifactId><optional>true</optional></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter</artifactId></dependency>
    <!-- tests -->
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>com.xuxueli</groupId><artifactId>xxl-job-core</artifactId><scope>test</scope></dependency>
  </dependencies>
</project>
```

- [ ] **Step 2: 聚合器注册**——4 个父 pom 的 `<modules>` 追加上述模块（位置照各文件现有顺序，platform 加在 forge-platform-storage 后，starters 两个加在 forge-audit-starter 后，contracts/services 加在末尾）

- [ ] **Step 3: BOM 版本与坐标**——`forge-bom/pom.xml` properties 段加：

```xml
<fesod.version>2.1.0-incubating</fesod.version>
<xxl-job.version>2.4.0</xxl-job.version>
<awssdk.version>2.31.35</awssdk.version>
```

dependencyManagement（模块坐标段照现有格式追加 5 行：forge-platform-excel / forge-contract-exchange / forge-service-exchange / forge-storage-starter / forge-job-starter），第三方段加：

```xml
<dependency>
  <groupId>org.apache.fesod</groupId>
  <artifactId>fesod-sheet</artifactId>
  <version>${fesod.version}</version>
</dependency>
<dependency>
  <groupId>com.xuxueli</groupId>
  <artifactId>xxl-job-core</artifactId>
  <version>${xxl-job.version}</version>
</dependency>
<dependency>
  <groupId>software.amazon.awssdk</groupId>
  <artifactId>awssdk-bom</artifactId>
  <version>${awssdk.version}</version>
  <type>pom</type>
  <scope>import</scope>
</dependency>
```

（awssdk 版本实施首日在 Maven Central 核对取当期最新 2.x 后锁定，后续不再动）

- [ ] **Step 4: 全量编译验证**

Run: `./mvnw -q -DskipTests compile`
Expected: BUILD SUCCESS（空模块可编译；awssdk/fesod/xxl-job 可解析）

- [ ] **Step 5: Commit**

```bash
git add forge-platform/forge-platform-excel forge-contracts/forge-contract-exchange forge-services/forge-service-exchange forge-starters/forge-storage-starter forge-starters/forge-job-starter forge-platform/pom.xml forge-contracts/pom.xml forge-services/pom.xml forge-starters/pom.xml forge-bom/pom.xml
git commit -m "feat(exchange): 五模块骨架 + BOM 版本入口（fesod/xxl-job/awssdk）"
```

---

### Task 2: platform-excel 注解与元模型

**Files:**
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ExchangeSheet.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ExchangeColumn.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/WriteMode.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ExchangeSheetMeta.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ColumnMeta.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/SheetMetaParser.java`
- Test: `forge-platform/forge-platform-excel/src/test/java/io/github/luckybearbear/forge/platform/excel/SheetMetaParserTest.java`

**Interfaces:**
- Consumes: fesod 注解 `org.apache.fesod.sheet.annotation.ExcelProperty`（行 POJO 列名绑定，与 com.alibaba.excel 同构）
- Produces（后续任务与接入方依赖的确切签名）:
  - `@ExchangeSheet(String key, String name)` —— 标注行 POJO
  - `@ExchangeColumn(String optionsProvider default "", String dictType default "", int maxLength default 128)` —— 标注字段
  - `enum WriteMode { UPSERT, INSERT_ONLY }`
  - `record ExchangeSheetMeta(String key, String name, Class<?> rowType, WriteMode writeMode, String businessKey, String authority)`
  - `record ColumnMeta(String field, String header, String optionsProvider, String dictType, int maxLength)`
  - `SheetMetaParser.columns(Class<?> rowType)` → `List<ColumnMeta>`；`SheetMetaParser.sheetOf(Class<?> rowType)` → `@ExchangeSheet`（缺注解抛 IllegalArgumentException）

- [ ] **Step 1: 写失败测试**

```java
package io.github.luckybearbear.forge.platform.excel;

import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SheetMetaParserTest {

    @ExchangeSheet(key = "mold", name = "模具")
    static class Row {
        @ExcelProperty("模具编码") String moldNumber;
        @ExcelProperty("名称") @ExchangeColumn(maxLength = 128) String name;
        @ExchangeSheet(key = "x", name = "x") String nested; // 无关字段不干扰
        @ExchangeColumn(optionsProvider = "moldStatus") @ExcelProperty("状态") String status;
    }

    @Test
    void parsesColumnsInDeclarationOrderWithExcelPropertyHeaders() {
        var cols = SheetMetaParser.columns(Row.class);
        assertThat(cols).extracting(ColumnMeta::header)
                .containsExactly("模具编码", "名称", "状态");
        assertThat(cols.get(2).optionsProvider()).isEqualTo("moldStatus");
        assertThat(cols.get(1).maxLength()).isEqualTo(128);
    }

    @Test
    void sheetAnnotationRequired() {
        assertThatThrownBy(() -> SheetMetaParser.sheetOf(String.class))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
```

- [ ] **Step 2: 运行验证失败**

Run: `./mvnw -q -pl forge-platform/forge-platform-excel test`
Expected: 编译失败（SheetMetaParser/注解不存在）

- [ ] **Step 3: 实现**（注解两个 + record 两个 + 枚举一个 + 解析器；全部手写访问器，无 Lombok）

`SheetMetaParser` 核心（`Arrays.stream(rowType.getDeclaredFields())` 过滤带 `@ExcelProperty` 的字段，按声明序取 header/`@ExchangeColumn` 属性组装 `ColumnMeta`；`sheetOf` 用 `rowType.getAnnotation(ExchangeSheet.class)`，null 即抛）。注解与 record 按 Interfaces 段签名逐字实现（`@Target(FIELD)`/`@Target(TYPE)`、`@Retention(RUNTIME)`）。

- [ ] **Step 4: 运行验证通过**

Run: `./mvnw -q -pl forge-platform/forge-platform-excel test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add forge-platform/forge-platform-excel
git commit -m "feat(excel): 列模型注解与元模型解析（@ExchangeSheet/@ExchangeColumn/SheetMetaParser）"
```

---

### Task 3: platform-excel 模板生成（样式 + 隐藏 sheet 下拉）

**Files:**
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ColumnOption.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ColumnSelectProvider.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/TemplateGenerator.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/SelectSheetWriteHandler.java`
- Test: `forge-platform/forge-platform-excel/src/test/java/io/github/luckybearbear/forge/platform/excel/TemplateGeneratorTest.java`

**Interfaces:**
- Produces:
  - `record ColumnOption(String label, String value)` —— label 供下拉/导出显示，value 供导入解析回存
  - `interface ColumnSelectProvider { String getName(); List<ColumnOption> getOptions(); }` —— 接入方命名 SPI bean（引擎不依赖任何字典服务）
  - `TemplateGenerator.generate(Class<?> rowType, List<ColumnSelectProvider> providers, OutputStream out)` —— 写空模板（一行表头）
  - `SelectSheetWriteHandler(Map<Integer, List<ColumnOption>> columnIndexToOptions, int firstRow, int lastRow)` —— fesod `SheetWriteHandler`，隐藏 sheet + 公式引用数据验证（绕开显式列表 255 字符限制），默认作用行 1~2000

- [ ] **Step 1: 写失败测试**（读回验证：用 fesod 读生成文件，断言表头行 + 隐藏 sheet 存在 + 数据验证公式引用）

```java
package io.github.luckybearbear.forge.platform.excel;

import org.apache.fesod.sheet.FesodSheet;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

class TemplateGeneratorTest {

    @ExchangeSheet(key = "t", name = "T")
    static class Row {
        @ExcelProperty("编码") String code;
        @ExchangeColumn(optionsProvider = "st") @ExcelProperty("状态") String status;
    }

    static class StProvider implements ColumnSelectProvider {
        public String getName() { return "st"; }
        public List<ColumnOption> getOptions() {
            return List.of(new ColumnOption("在用", "ENABLED"), new ColumnOption("停用", "DISABLED"));
        }
    }

    @Test
    void generatesHeaderRowAndHiddenSelectSheetWithDataValidation() throws Exception {
        var out = new ByteArrayOutputStream();
        TemplateGenerator.generate(Row.class, List.of(new StProvider()), out);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet main = wb.getSheetAt(0);
            assertThat(main.getRow(0).getCell(0).getStringCellValue()).isEqualTo("编码");
            Sheet hidden = wb.getSheet("st");
            assertThat(hidden).isNotNull();
            assertThat(hidden.isSheetHidden()).isTrue();
            assertThat(hidden.getRow(0).getCell(0).getStringCellValue()).isEqualTo("在用");
            assertThat(main.getDataValidations()).isNotEmpty(); // 公式引用下拉已挂
        }
    }
}
```

（import 断言用 org.assertj.core.api.Assertions.assertThat）

- [ ] **Step 2: 运行验证失败** —— Run: `./mvnw -q -pl forge-platform/forge-platform-excel test`，Expected: 编译失败

- [ ] **Step 3: 实现**
  - `TemplateGenerator.generate`：`FesodSheet.write(out, rowType).sheet(name).registerWriteHandler(new SelectSheetWriteHandler(providerIndexMap, 1, 2000)).doWrite(List.of())`；列宽自适应用 fesod `.registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())`（fesod 内置，等价 yudao ColumnWidthMatchStyleStrategy）
  - `SelectSheetWriteHandler.afterSheetCreate(...)`：为每个有 options 的列建隐藏 sheet（名=provider 名，一行一 label），`DataValidationHelper.createFormulaListLiteral? 不——用 `createListConstraint("'" + hiddenName + "'!$A$1:$A$" + n)`，`CellRangeAddressList(colIdx, colIdx, 1, lastRow)`，`setDataValidation`；`workbook.setSheetHidden(hiddenIndex, true)`

- [ ] **Step 4: 运行验证通过** —— 同 Step 2 命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-platform/forge-platform-excel && git commit -m "feat(excel): 模板生成（表头样式/列宽自适应/隐藏 sheet 下拉）"`

---

### Task 4: platform-excel 解析与校验管线

**Files:**
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/RowResult.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/RowError.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ImportParser.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ImportChunkHandler.java`
- Test: `forge-platform/forge-platform-excel/src/test/java/io/github/luckybearbear/forge/platform/excel/ImportParserTest.java`

**Interfaces:**
- Consumes: Task 2 `ColumnMeta/SheetMetaParser`、Task 3 `ColumnSelectProvider/ColumnOption`
- Produces:
  - `record RowError(int rowIndex, List<String> messages)`（rowIndex 从 1 起=Excel 行号）
  - `record RowResult<T>(int rowIndex, T row, boolean valid, List<String> errors)`
  - `interface ImportChunkHandler<T> { void onChunk(List<RowResult<T>> chunk); boolean cancelled(); }` —— cancelled() 每 chunk 间隙被调（协作式取消探针）
  - `ImportParser.parse(InputStream in, ExchangeSheetMeta meta, List<ColumnSelectProvider> providers, jakarta.validation.Validator validator, ImportChunkHandler<T> handler)` —— SAX 逐行 → T 绑定（fesod `@ExcelProperty`）→ 标签→值转换（options 列）→ Bean Validation 逐行 → 按 chunkSize(默认 500，构造器可传) 回调；行数上限抛 `ImportParser.RowLimitExceededException`；数据区合并单元格命中行 → 行错误"请使用标准模板"
  - 公式缓存值：fesod 默认读缓存值，空缓存值表现为空值由必填校验兜底（spec §9）

- [ ] **Step 1: 写失败测试**（构造 xlsx：2 行合法 + 1 行 status 标签非法 + 1 行 name 空违反 @NotBlank；断言 chunk 回调的 valid/errors 与标签转换）

```java
package io.github.luckybearbear.forge.platform.excel;

import jakarta.validation.Validation;
import jakarta.validation.constraints.NotBlank;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

class ImportParserTest {

    @ExchangeSheet(key = "t", name = "T")
    static class Row {
        @ExcelProperty("编码") @NotBlank String code;
        @ExchangeColumn(optionsProvider = "st") @ExcelProperty("状态") String status;
        // getter/setter 手写（无 Lombok）：code/status 两对
        public String getCode() { return code; } public void setCode(String v) { code = v; }
        public String getStatus() { return status; } public void setStatus(String v) { status = v; }
    }

    private static List<RowResult<Row>> parse(byte[] xlsx) {
        var collected = new ArrayList<RowResult<Row>>();
        ImportParser.parse(new ByteArrayInputStream(xlsx),
                new ExchangeSheetMeta("t", "T", Row.class, WriteMode.UPSERT, "code", "t:import"),
                List.of(new Provider()),
                Validation.buildDefaultValidatorFactory().getValidator(),
                chunk -> { collected.addAll(chunk); return false; });
        return collected;
    }
    // Provider: name "st"，options 在用=ENABLED/停用=DISABLED（同 Task 3 测试）

    @Test
    void bindsValidatesAndConvertsLabelToValue() {
        var results = parse(TestSheets.moldLike()); // 测试工具：静态构造 4 行 xlsx（见 Step 3 TestSheets）
        assertThat(results).hasSize(4);
        assertThat(results.get(0).row().getStatus()).isEqualTo("ENABLED"); // 标签→值
        assertThat(results.get(1).valid()).isTrue();
        assertThat(results.get(2).valid()).isFalse();                    // 非法标签
        assertThat(results.get(3).valid()).isFalse();                    // @NotBlank 违反
    }
}
```

`TestSheets`（同包测试工具类）：用 fesod write 写 `List<Map<Integer,String>>` 或 headless POI 构造指定单元格内容的 xlsx 字节，供本任务与 Task 5 复用；"非法标签"= status 列填 "随便写"，"空编码"行 code 列留空。

- [ ] **Step 2: 运行验证失败** —— Run: `./mvnw -q -pl forge-platform/forge-platform-excel test`，Expected: 编译失败

- [ ] **Step 3: 实现**
  - fesod 读取：`FesodSheet.read(in, meta.rowType(), listener).extraRead(CellExtraTypeEnum.MERGE).build()`?? 修正：构建器链为 `FesodSheet.read(in, rowType, listener).extraRead(...).sheet().doRead()`（照 fesod/easyexcel 惯例，包 `org.apache.fesod.sheet.*`）；`AnalysisEventListener<T>` 的 `invoke(T row, AnalysisContext ctx)` 取 `ctx.readRowHolder().getRowIndex()`；`extra(CellExtra, ctx)` 记录合并区命中行集合
  - 每 chunk：`validator.validate(row)` 收集消息；options 列先做标签→值（找不到→行错误"状态取值不合法: xxx"）
  - 行数超 maxRows（构造器参数，默认 100000）抛 `RowLimitExceededException`

- [ ] **Step 4: 运行验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-platform/forge-platform-excel && git commit -m "feat(excel): 导入解析管线（绑定/标签转换/Bean Validation/合并单元格拒斥/行数上限）"`

---

### Task 5: platform-excel 错误报告与流式写出

**Files:**
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ErrorReportWriter.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/ErrorRowStyleHandler.java`
- Create: `forge-platform/forge-platform-excel/src/main/java/io/github/luckybearbear/forge/platform/excel/StreamingSheetWriter.java`
- Test: `forge-platform/forge-platform-excel/src/test/java/io/github/luckybearbear/forge/platform/excel/ErrorReportWriterTest.java`

**Interfaces:**
- Consumes: Task 3 `ColumnSelectProvider`（导出"值→标签"反向转换）
- Produces:
  - `ErrorReportWriter.write(Class<?> rowType, List<RowResult<?>> errors, OutputStream out)` —— 错误行原样回写 + 整行标红 + 首列批注写错误原因（多行以"；"连接）
  - `StreamingSheetWriter<T>(Class<T> rowType, OutputStream out, Map<String,ColumnSelectProvider> providers)` —— `writeBatch(List<T>)` 增量写（值→标签转换）+ `finish()`
  - 错误报告/导出产物均为完整 .xlsx 字节流，调用方（Task 14）负责落存储

- [ ] **Step 1: 写失败测试**（生成报告后 POI 读回：断言行数、红色填充、批注文本、标签列值）

```java
package io.github.luckybearbear.forge.platform.excel;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class ErrorReportWriterTest {

    @ExchangeSheet(key = "t", name = "T")
    static class Row { /* code/status 字段 + 手写访问器，同 Task 4 */ }

    @Test
    void writesErrorRowsWithRedFillAndComment() throws Exception {
        var row = new Row(); row.setCode("M-1"); row.setStatus("BAD");
        var rr = new RowResult<Row>(2, row, false, List.of("状态取值不合法: BAD"));
        var out = new ByteArrayOutputStream();
        ErrorReportWriter.write(Row.class, List.of(rr), out);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet sheet = wb.getSheetAt(0);
            Cell first = sheet.getRow(1).getCell(0);
            assertThat(first.getStringCellValue()).isEqualTo("M-1");
            assertThat(first.getCellComment()).isNotNull();
            assertThat(first.getCellComment().getString().getString()).contains("状态取值不合法");
            assertThat(first.getCellStyle().getFillForegroundColorColor()).isNotNull(); // 标红
        }
    }
}
```

- [ ] **Step 2: 运行验证失败** —— Run: `./mvnw -q -pl forge-platform/forge-platform-excel test`

- [ ] **Step 3: 实现**
  - `ErrorReportWriter`：fesod write（head=rowType）+ 注册 `ErrorRowStyleHandler(Map<Integer,String> rowIndexToMessage)`（`RowWriteHandler.afterRowDispose` 设 FillPatternType.SOLID_FOREGROUND 红色 + drawing patriarch 给首列 `createCellComment`）；输出首列前置"行号"列 → 实现为 rowType 前插一列 @ExcelProperty("行号")？**不**：批注已含行号，报告列与模板一致，行号在批注首部（"第 3 行：…"）
  - `StreamingSheetWriter`：`FesodSheet.write(out, rowType).sheet(name)` 持有 `ExcelWriter`，`writeBatch` 逐批 `writer.write(list, sheet)`，`finish()` 关闭 writer；值→标签：写出前把 options 列字段值替换为 label（反射 set，provider 缺 label 时原样）

- [ ] **Step 4: 运行验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-platform/forge-platform-excel && git commit -m "feat(excel): 错误报告生成（标红+批注）与流式写出器"`

---

### Task 6: StorageClient 扩展 + local 实现 + starter 装配

**Files:**
- Modify: `forge-platform/forge-platform-storage/src/main/java/io/github/luckybearbear/forge/platform/storage/StorageClient.java`
- Create: `forge-starters/forge-storage-starter/src/main/java/io/github/luckybearbear/forge/starter/storage/StorageProperties.java`
- Create: `forge-starters/forge-storage-starter/src/main/java/io/github/luckybearbear/forge/starter/storage/LocalStorageClient.java`
- Create: `forge-starters/forge-storage-starter/src/main/java/io/github/luckybearbear/forge/starter/storage/ForgeStorageAutoConfiguration.java`
- Create: `forge-starters/forge-storage-starter/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Test: `forge-starters/forge-storage-starter/src/test/java/io/github/luckybearbear/forge/starter/storage/LocalStorageClientTest.java`

**Interfaces:**
- Produces:
  - `StorageClient` 新增：`void delete(String key)`、`boolean exists(String key)`（store/read 语义不变；key 由实现自管寻址）
  - `StorageProperties`：`forge.storage.type`（local|minio，默认 local）、`forge.storage.local.base-dir`（默认 `${java.io.tmpdir}/forge-storage`）、`forge.storage.minio.{endpoint,access-key,secret-key,bucket,ensure-bucket}`
  - `LocalStorageClient(Path baseDir)` —— key 规则：`yyyyMM/<uuid>` 原文件后缀保留；实现 `StorageClient` 全五方法
  - 自动配置：`@ConditionalOnMissingBean(StorageClient.class)` 先让位；type=local 装配 local 实现（minio 实现条件装配占位于 Task 7 补入同配置类）

- [ ] **Step 1: 写失败测试**（temp 目录 roundtrip：store→exists→read→delete）

```java
package io.github.luckybearbear.forge.starter.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class LocalStorageClientTest {

    @Test
    void storeReadExistsDeleteRoundtrip(@TempDir Path dir) throws Exception {
        var client = new LocalStorageClient(dir);
        var key = client.store(new ByteArrayInputStream("hello".getBytes()), "a.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThat(client.exists(key)).isTrue();
        try (var in = client.read(key)) {
            assertThat(new String(in.readAllBytes())).isEqualTo("hello");
        }
        assertThat(key).endsWith(".xlsx");
        client.delete(key);
        assertThat(client.exists(key)).isFalse();
    }
}
```

- [ ] **Step 2: 运行验证失败** —— Run: `./mvnw -q -pl forge-starters/forge-storage-starter test`

- [ ] **Step 3: 实现**（StorageClient 加两方法；LocalStorageClient 用 `Files.createDirectories`/`Files.copy`/`Files.deleteIfExists`；AutoConfiguration `@AutoConfiguration @EnableConfigurationProperties(StorageProperties.class)`，`@Bean @ConditionalOnMissingBean StorageClient storageClient(props)` 按 type 分支 local；imports 文件写 `io.github.luckybearbear.forge.starter.storage.ForgeStorageAutoConfiguration`）

- [ ] **Step 4: 运行验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-platform/forge-platform-storage forge-starters/forge-storage-starter && git commit -m "feat(storage): StorageClient 扩 delete/exists + local 实现与装配（forge.storage.type）"`

---

### Task 7: S3 兼容实现 + MinIO 容器集成测试

**Files:**
- Create: `forge-starters/forge-storage-starter/src/main/java/io/github/luckybearbear/forge/starter/storage/S3StorageClient.java`
- Modify: `forge-starters/forge-storage-starter/src/main/java/io/github/luckybearbear/forge/starter/storage/ForgeStorageAutoConfiguration.java`
- Test: `forge-starters/forge-storage-starter/src/test/java/io/github/luckybearbear/forge/starter/storage/S3StorageClientIntegrationTest.java`

**Interfaces:**
- Consumes: Task 6 StorageProperties（minio 段）
- Produces:
  - `S3StorageClient(software.amazon.awssdk.services.s3.S3Client s3, String bucket)` —— 实现五方法（store=putObject+返回 `yyyyMM/<uuid>.<ext>` key；ensure-bucket 在装配时 `createBucket`（BucketAlreadyOwnedByYou 吞掉））

- [ ] **Step 1: 写失败集成测试**（GenericContainer 起 MinIO——同 AbstractIntegrationTest 的 REDIS 模式，无 Docker 自动 skip）

```java
package io.github.luckybearbear.forge.starter.storage;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import java.io.ByteArrayInputStream;
import java.net.URI;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class S3StorageClientIntegrationTest {

    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>("minio/minio:latest")
            .withCommand("server /data")
            .withEnv("MINIO_ROOT_USER", "forge").withEnv("MINIO_ROOT_PASSWORD", "forge123456")
            .withExposedPorts(9000);

    private S3Client client() {
        return S3Client.builder()
                .endpointOverride(URI.create("http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000)))
                .region(Region.US_EAST_1)
                .credentialsProvider(
                        software.amazon.awssdk.auth.credentials.AwsBasicCredentials.create("forge", "forge123456"))
                .forcePathStyle(true) // MinIO 必须 path-style
                .build();
    }

    @Test
    void roundtripAgainstRealMinio() throws Exception {
        var s3 = client();
        var bucket = "forge-test";
        s3.createBucket(b -> b.bucket(bucket)); // 已存在则抛 BucketAlreadyOwnedByYou——catch 忽略
        var storage = new S3StorageClient(s3, bucket);
        var key = storage.store(new ByteArrayInputStream("hello".getBytes()), "a.xlsx", "application/octet-stream");
        assertThat(storage.exists(key)).isTrue();
        try (var in = storage.read(key)) {
            assertThat(new String(in.readAllBytes())).isEqualTo("hello");
        }
        storage.delete(key);
        assertThat(storage.exists(key)).isFalse();
    }
}
```

- [ ] **Step 2: 运行验证失败/跳过** —— Run: `./mvnw -q -pl forge-starters/forge-storage-starter test`（无 Docker 环境：skipped；有 Docker：编译失败→实现后转绿。执行者如实记录本机是否跳过）

- [ ] **Step 3: 实现 S3StorageClient + 装配分支**（type=minio 时构建 S3Client bean + ensure-bucket 开关）

- [ ] **Step 4: 运行验证通过（或无 Docker 跳过 + 单测兜底：把 store/read 的参数拼装抽包级可见方法做纯单测）**

- [ ] **Step 5: Commit** —— `git add forge-starters/forge-storage-starter && git commit -m "feat(storage): S3 兼容实现（MinIO 实证）+ type=minio 装配"`

---

### Task 8: forge-job-starter

**Files:**
- Create: `forge-starters/forge-job-starter/src/main/java/io/github/luckybearbear/forge/starter/job/JobProperties.java`
- Create: `forge-starters/forge-job-starter/src/main/java/io/github/luckybearbear/forge/starter/job/ForgeJobAutoConfiguration.java`
- Create: `forge-starters/forge-job-starter/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Test: `forge-starters/forge-job-starter/src/test/java/io/github/luckybearbear/forge/starter/job/ForgeJobAutoConfigurationTest.java`

**Interfaces:**
- Produces:
  - `JobProperties`：`forge.job.enabled`（默认 **false**——与 yudao 反转：库形态底座不隐式要求 xxl-job-admin 部署）、`forge.job.admin-addresses`、`forge.job.access-token`、`forge.job.executor.{app-name,ip,port,log-path,log-retention-days}`
  - `ForgeJobAutoConfiguration`：`@EnableScheduling` 恒开（基线，清理任务用）；`XxlJobExecutor` bean 仅 `enabled=true` 且类路径有 `XxlJobSpringExecutor` 时装配

- [ ] **Step 1: 写失败测试**（ApplicationContextRunner 条件装配三态）

```java
package io.github.luckybearbear.forge.starter.job;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class ForgeJobAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(ForgeJobAutoConfiguration.class));

    @Test
    void disabledByDefault_noXxlExecutorButSchedulingOn() {
        runner.run(ctx -> {
            assertThat(ctx).doesNotHaveBean(com.xxl.job.core.executor.XxlJobExecutor.class);
            assertThat(ctx).hasBean("org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor");
        });
    }

    @Test
    void enabledAssemblesExecutor() {
        runner.withPropertyValues(
                "forge.job.enabled=true",
                "forge.job.admin-addresses=http://localhost:9090/xxl-job-admin",
                "forge.job.executor.app-name=forge-demo",
                "forge.job.executor.log-path=./logs/xxl-job")
            .run(ctx -> assertThat(ctx).hasSingleBean(com.xxl.job.core.executor.XxlJobExecutor.class));
    }
}
```

- [ ] **Step 2: 运行验证失败** —— Run: `./mvnw -q -pl forge-starters/forge-job-starter test`

- [ ] **Step 3: 实现**（properties record + @ConfigurationProperties；AutoConfiguration 照 yudao `YudaoXxlJobAutoConfiguration` 结构改写：`@ConditionalOnClass(XxlJobSpringExecutor.class)` + `@ConditionalOnProperty(prefix="forge.job", name="enabled", havingValue="true")`——注意**无 matchIfMissing**；`@EnableScheduling` 放独立内部 @Configuration 恒生效；executor bean 填参照 yudao：ip/port/appname/logPath/logRetentionDays/adminAddresses/accessToken）

- [ ] **Step 4: 运行验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-starters/forge-job-starter && git commit -m "feat(job): 调度底座 starter（@EnableScheduling 基线 + xxl-job opt-in 装配）"`

---

### Task 9: forge-contract-exchange

**Files:**
- Create: `forge-contracts/forge-contract-exchange/src/main/java/io/github/luckybearbear/forge/contract/exchange/ExchangeErrorCodes.java`
- Create: `forge-contracts/forge-contract-exchange/src/main/java/io/github/luckybearbear/forge/contract/exchange/ExchangeTaskCompleted.java`
- Test: `forge-contracts/forge-contract-exchange/src/test/java/io/github/luckybearbear/forge/contract/exchange/ExchangeErrorCodesTest.java`

**Interfaces:**
- Produces:
  - `ExchangeErrorCodes implements ErrorCode`：`EXCH_MODEL_NOT_FOUND("EXCH-0400", "模型未注册或参数无效: {}")`、`EXCH_NOT_FOUND("EXCH-0404", "任务或文件不存在: {}")`、`EXCH_CONFLICT("EXCH-0409", "状态冲突: {}")`、`EXCH_FILE_REJECTED("EXCH-0415", "文件类型不支持或超限: {}")`
  - `record ExchangeTaskCompleted(String tenantId, String taskId, String type, String modelKey, String status, long successRows, long errorRows, java.time.Instant occurredAt)`

- [ ] **Step 1: 写失败测试**（照 TenantErrorCodesTest：断言码值符合正则 `^[A-Z][A-Z0-9]{1,9}-\d{4}$` 且四码枚举齐全）

- [ ] **Step 2: 验证失败** —— Run: `./mvnw -q -pl forge-contracts/forge-contract-exchange test`

- [ ] **Step 3: 实现**（enum 结构逐字照 TenantErrorCodes：code()/defaultMessage() 覆写；事件 record 照 TenantCreated：字段序 + javadoc 注明"payload 必带 tenantId"铁律）

- [ ] **Step 4: 验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-contracts/forge-contract-exchange && git commit -m "feat(exchange): EXCH- 错误码与 ExchangeTaskCompleted 契约事件"`

---

### Task 10: service-exchange 实体、迁移与自动配置

**Files:**
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/ExchangeServiceAutoConfiguration.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/domain/ExchangeTaskEntity.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/domain/ExchangeTaskType.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/domain/ExchangeTaskStatus.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/domain/ExchangeFileEntity.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/domain/ExchangeTaskRepository.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/domain/ExchangeFileRepository.java`
- Create: `forge-services/forge-service-exchange/src/main/resources/db/migration/V202611191000__create_exchange_tables.sql`
- Create: `forge-services/forge-service-exchange/src/main/resources/db/migration/V202611191100__seed_exchange_permissions.sql`
- Create: `forge-services/forge-service-exchange/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/service/exchange/ExchangeServiceAutoConfigurationTest.java`

**Interfaces:**
- Consumes: AbstractTenantEntity；OrganizationServiceAutoConfiguration 样板；Task 9 契约
- Produces（Task 11-15 依赖）:
  - `ExchangeTaskEntity` 列：`type`(VARCHAR 16)、`model_key`(VARCHAR 64)、`status`(VARCHAR 16)、`processed_rows/success_rows/error_rows`(BIGINT 默认 0)、`source_file_id/result_file_id/error_report_file_id`(VARCHAR 36 可空)、`error_message`(VARCHAR 1024)、`started_at/finished_at`(TIMESTAMPTZ)；业务方法：`markRunning()/bump(chunk)/finish(status,errorMessage)` 由仓储 @Modifying 承担（见 Task 13）
  - `enum ExchangeTaskType { IMPORT, EXPORT }`、`enum ExchangeTaskStatus { PENDING, RUNNING, SUCCESS, PARTIAL_SUCCESS, FAILED, CANCELED }`
  - `ExchangeFileEntity` 列：`storage_key`(VARCHAR 512)、`filename`(VARCHAR 256)、`content_type`(VARCHAR 128)、`size_bytes`(BIGINT)
  - 两个 `JpaRepository` + 状态迁移 `@Modifying` 查询方法（Task 13 定义签名后补在此仓储）

- [ ] **Step 1: 写失败测试**（ApplicationContextRunner：AutoConfiguration 装配后 Validator bean 存在、组件扫描拾取本包；不起 PG）

```java
package io.github.luckybearbear.forge.service.exchange;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class ExchangeServiceAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(ExchangeServiceAutoConfiguration.class));

    @Test
    void providesJakartaValidatorBean() {
        runner.run(ctx -> assertThat(ctx).hasSingleBean(jakarta.validation.Validator.class));
    }
}
```

- [ ] **Step 2: 验证失败** —— Run: `./mvnw -q -pl forge-services/forge-service-exchange test`

- [ ] **Step 3: 实现**
  - 实体/枚举照 Interfaces 列；AutoConfiguration 照抄 Organization 模板（本包根 + domain 子包扫描）+ `@Bean @ConditionalOnMissingBean Validator`（`Validation.buildDefaultValidatorFactory().getValidator()`）
  - `V202611191000__create_exchange_tables.sql`（照 org 表模式；**无 version 列的进度更新走 @Modifying 不触乐观锁**——实体保留 version 列但进度更新不经过实体）：

```sql
-- 引入引出域表（spec §6.1/§5.3）：两表均为租户表。
CREATE TABLE exchange_task (
    id VARCHAR(36) PRIMARY KEY, tenant_id VARCHAR(36) NOT NULL,
    type VARCHAR(16) NOT NULL, model_key VARCHAR(64) NOT NULL, status VARCHAR(16) NOT NULL,
    processed_rows BIGINT NOT NULL DEFAULT 0, success_rows BIGINT NOT NULL DEFAULT 0, error_rows BIGINT NOT NULL DEFAULT 0,
    source_file_id VARCHAR(36), result_file_id VARCHAR(36), error_report_file_id VARCHAR(36),
    error_message VARCHAR(1024), started_at TIMESTAMPTZ, finished_at TIMESTAMPTZ,
    version BIGINT, created_by VARCHAR(36), created_at TIMESTAMPTZ, updated_by VARCHAR(36), updated_at TIMESTAMPTZ, deleted BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_exchange_task_tenant_status ON exchange_task (tenant_id, status, created_at) WHERE deleted = FALSE;
CREATE INDEX idx_exchange_task_tenant_creator ON exchange_task (tenant_id, created_by) WHERE deleted = FALSE;

CREATE TABLE exchange_file (
    id VARCHAR(36) PRIMARY KEY, tenant_id VARCHAR(36) NOT NULL,
    storage_key VARCHAR(512) NOT NULL, filename VARCHAR(256) NOT NULL, content_type VARCHAR(128), size_bytes BIGINT NOT NULL DEFAULT 0,
    version BIGINT, created_by VARCHAR(36), created_at TIMESTAMPTZ, updated_by VARCHAR(36), updated_at TIMESTAMPTZ, deleted BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_exchange_file_tenant ON exchange_file (tenant_id) WHERE deleted = FALSE;
```

  - `V202611191100__seed_exchange_permissions.sql`（auth_permission 集中字典新增行，type=BUTTON，version 照 V202611190100 回填口径=0）：

```sql
-- 引入引出域平台级权限点（spec §7.2；字典归 authorization 域管，本特性仅新增行）
INSERT INTO auth_permission (id, code, name, type, created_at, version, deleted)
VALUES ('perm-node-exch-import', 'exchange:import', '导入任务-发起', 'BUTTON', now(), 0, FALSE),
       ('perm-node-exch-export', 'exchange:export', '导出任务-发起', 'BUTTON', now(), 0, FALSE),
       ('perm-node-exch-task',   'exchange:task:view', '任务中心-查看与下载', 'BUTTON', now(), 0, FALSE);
```

- [ ] **Step 4: 验证通过** —— 同命令 + `./mvnw -q -DskipTests compile`，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-services/forge-service-exchange && git commit -m "feat(exchange): 任务/文件实体 + 建表与权限种子迁移 + 自动配置骨架"`

---

### Task 11: 文件服务与保留期清理

**Files:**
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeFileService.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeProperties.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/RetentionCleaner.java`
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeFileServiceTest.java`
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/service/exchange/app/RetentionCleanerTest.java`

**Interfaces:**
- Consumes: Task 6 `StorageClient`、Task 10 实体/仓储
- Produces:
  - `ExchangeProperties`：`forge.exchange.{max-file-size-bytes:20971520, max-rows:100000, chunk-size:500, max-concurrent-tasks:4, retention-days:7}`
  - `ExchangeFileService.store(InputStream, filename, contentType) → ExchangeFileEntity`（校验大小上限超限抛 `BusinessException(EXCH_FILE_REJECTED)`；写 StorageClient + 元数据行）；`open(fileId) → ExchangeFileEntity`（跨租户不可见由判别式天然 404）；`readContent(fileId) → InputStream`；`cleanupExpired(Instant cutoff) → int`（元数据软删 + StorageClient.delete）
  - `RetentionCleaner`：`@Scheduled(cron = "0 30 3 * * *")` 调 `cleanupExpired(now - retentionDays)`（单实例直跑；多实例 ShedLock 列演进项）

- [ ] **Step 1: 写失败测试**（store/超限拒/清理——StorageClient 用内存假实现，Repository 用 mock 或 @DataJpaTest 二选一，照 service-organization 现有测试形态；本任务给纯 Mockito 版）

```java
package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.storage.StorageClient;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ExchangeFileServiceTest {

    private final StorageClient storage = mock(StorageClient.class);
    private final io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileRepository files =
            mock(io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileRepository.class);
    private final ExchangeFileService service =
            new ExchangeFileService(storage, files, new ExchangeProperties());

    @Test
    void rejectsOversizeFile() {
        var big = new ByteArrayInputStream(new byte[21 * 1024 * 1024]);
        assertThatThrownBy(() -> service.store(big, "a.xlsx", "application/octet-stream"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode().code())
                .isEqualTo(ExchangeErrorCodes.EXCH_FILE_REJECTED.code());
    }

    @Test
    void cleanupSoftDeletesMetadataAndStorageObject() {
        when(files.findExpiredBefore(any(Instant.class))).thenReturn(List.of(new StubFile()));
        int n = service.cleanupExpired(Instant.now());
        assertThat(n).isEqualTo(1);
        verify(storage).delete(anyString());
        verify(files).softDeleteAll(anyList());
    }
    // StubFile：ExchangeFileEntity 演化构造造一行（storage_key="k", …）
}
```

（`findExpiredBefore/softDeleteAll` 为本任务在 ExchangeFileRepository 上新增的 @Query/@Modifying 方法，签名照此。）

- [ ] **Step 2: 验证失败** —— Run: `./mvnw -q -pl forge-services/forge-service-exchange test`

- [ ] **Step 3: 实现**（服务+属性+清理器；@Scheduled 方法体仅委托 service.cleanupExpired，便于测试直调）

- [ ] **Step 4: 验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-services/forge-service-exchange && git commit -m "feat(exchange): 文件服务（大小上限/元数据/保留期清理）"`

---

### Task 12: 模型注册表与权限校验

**Files:**
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/spi/ImportModel.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/spi/ExportModel.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/spi/ExchangeModels.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeModelRegistry.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeAuthorityChecker.java`
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeModelRegistryTest.java`

**Interfaces:**（**SPI 放服务模块 spi 包而非 platform-excel**——注册表/发现是任务中心职责，引擎保持纯库；接入方依赖 service-exchange 的 spi 包即可，符合"apps 可依赖 services"）
- Consumes: Task 2 `ExchangeSheetMeta/WriteMode`、Task 3 `ColumnSelectProvider`
- Produces:
  - `interface ImportModel<T> { ExchangeSheetMeta meta(); Map<String,T> loadExisting(Collection<String> keys); void saveBatch(List<T> rows); }`
  - `interface ExportModel<T> { ExchangeSheetMeta meta(); List<T> fetchPage(long offset, int limit); default long count() { return -1; } }`
  - `ExchangeModels.providers(List<ColumnSelectProvider> beans) → Map<String,ColumnSelectProvider>`（静态工具）
  - `ExchangeModelRegistry(List<ImportModel<?>>, List<ExportModel<?>>)`：`importModel(key)/exportModel(key) → ? extends …`（未注册抛 `BusinessException(EXCH_MODEL_NOT_FOUND, key)`）；`list() → 有序 (key,name,type)`；`providersOf(rowType)` 反射发现字段 `@ExchangeColumn(optionsProvider)` 对应 bean
  - `ExchangeAuthorityChecker.require(String… codes)`：`SecurityContextHolder.getContext().getAuthentication().getAuthorities()` 不含某码 → `BusinessException(EXCH_CONFLICT)`? **否**——无权限用 FORGE-0403 语义：抛 `org.springframework.security.access.AccessDeniedException("FORGE-0403")`（由 security 链统一 403；服务层不重复造码）

- [ ] **Step 1: 写失败测试**（注册/未注册/权限放行与拒绝两态——Authentication 用 `TestingAuthenticationToken` 塞 SecurityContextHolder，@AfterEach clear）

```java
package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.excel.*;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class ExchangeModelRegistryTest {

    @ExchangeSheet(key = "m", name = "M")
    record MRow(String code) {}

    static class MImport implements ImportModel<MRow> {
        public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("m", "M", MRow.class, WriteMode.UPSERT, "code", "m:import");
        }
        public Map<String, MRow> loadExisting(Collection<String> keys) { return Map.of(); }
        public void saveBatch(List<MRow> rows) {}
    }

    @Test
    void resolvesRegisteredModel_andThrowsForUnknown() {
        var registry = new ExchangeModelRegistry(List.of(new MImport()), List.of());
        assertThat(registry.importModel("m")).isInstanceOf(MImport.class);
        assertThatThrownBy(() -> registry.importModel("nope"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode().code())
                .isEqualTo(ExchangeErrorCodes.EXCH_MODEL_NOT_FOUND.code());
    }

    @Test
    void authorityCheckerPassesAndDenies() {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("u", "n", "m:import"));
        new ExchangeAuthorityChecker().require("m:import");
        assertThatThrownBy(() -> new ExchangeAuthorityChecker().require("m:export"))
                .isInstanceOf(AccessDeniedException.class);
        SecurityContextHolder.clearContext();
    }
}
```

- [ ] **Step 2: 验证失败** —— Run: `./mvnw -q -pl forge-services/forge-service-exchange test`

- [ ] **Step 3: 实现**（照测试；registry 构造时按 meta.key 建索引并校验重复 key 抛 IllegalStateException）

- [ ] **Step 4: 验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-services/forge-service-exchange && git commit -m "feat(exchange): ImportModel/ExportModel SPI + 注册表与权限校验器"`

---

### Task 13: 任务服务与状态机

**Files:**
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeTaskService.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeTaskStartupRecovery.java`
- Modify: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/domain/ExchangeTaskRepository.java`
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeTaskServiceTest.java`

**Interfaces:**
- Consumes: Task 10 实体/仓储、Task 11 Properties、Task 12 Registry/AuthorityChecker、Task 9 错误码
- Produces（Task 14/15 依赖的确切方法）:
  - `ExchangeTaskRepository` 新增 @Modifying/@Query：
    - `int markRunning(String id, Instant now)`（`WHERE id=:id AND status='PENDING'`）
    - `int bumpProgress(String id, long processed, long success, long error)`（无 version 校验，直更计数）
    - `int finish(String id, String status, long processed, long success, long error, String errorMessage, Instant now)`（`WHERE status='RUNNING'`——终态单次迁移）
    - `int requestCancel(String id, Instant now)`（PENDING→CANCELED 直迁，返回 0/1）
    - `List<ExchangeTaskEntity> findInterrupted()`（status IN (PENDING,RUNNING)）
    - `Optional<ExchangeTaskEntity> findActiveBy(String tenantId, String createdBy, String type, String modelKey)`（防重复提交查询）
    - `org.springframework.data.domain.Page<ExchangeTaskEntity> pageBy(type, status, Pageable)`
  - `ExchangeTaskService`：
    - `createImport(String modelKey, String sourceFileId) → ExchangeTaskEntity`（authority 双查：`exchange:import` + meta.authority；防重：findActiveBy 命中 → `BusinessException(EXCH_CONFLICT, 进行中任务 id)`；插 PENDING 行）
    - `createExport(String modelKey) → ExchangeTaskEntity`（同上，`exchange:export`）
    - `cancel(String id)`（requestCancel=0 且当前非 PENDING/RUNNING → `EXCH_NOT_FOUND/EXCH_CONFLICT`；RUNNING 中取消由执行器批间观测 status=CANCELED 停止——cancel 对 RUNNING 也置 CANCELED，执行器下一 chunk 前读状态退出）
    - `get(String id) → ExchangeTaskEntity`、`page(...)`、`setStatusGuardedBy(...) 内部`
  - `ExchangeTaskStartupRecovery implements ApplicationRunner`：启动把 findInterrupted 全部 `finish(FAILED,"中断")`

- [ ] **Step 1: 写失败测试**（Mockito：防重 409、cancel 状态迁移 0/1 两态、recovery 置 FAILED）

```java
package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.service.exchange.domain.*;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import io.github.luckybearbear.forge.platform.excel.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ExchangeTaskServiceTest {

    // fixtures：MImport（meta key "m"、authority "m:import"）、mock repo、mock registry、checker 直 new
    // setUp：SecurityContextHolder 塞 authorities 含 exchange:import 与 m:import

    @Test
    void createImport_rejectsWhenActiveTaskExists() {
        when(repo.findActiveBy(any(), any(), eq("IMPORT"), eq("m")))
                .thenReturn(Optional.of(mock(ExchangeTaskEntity.class)));
        assertThatThrownBy(() -> service.createImport("m", "f-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode().code())
                .isEqualTo("EXCH-0409");
    }

    @Test
    void cancel_runningTaskIsCancelledAndTerminalTaskConflicts() {
        when(repo.requestCancel(eq("t-running"), any())).thenReturn(1);
        when(repo.findById("t-done")).thenReturn(Optional.of(doneTask)); // status=SUCCESS
        service.cancel("t-running");                       // 不抛
        assertThatThrownBy(() -> service.cancel("t-done")).isInstanceOf(BusinessException.class);
    }
}
```

- [ ] **Step 2: 验证失败** —— Run: `./mvnw -q -pl forge-services/forge-service-exchange test`

- [ ] **Step 3: 实现**（仓储 @Modifying 方法附 `@Transactional` 声明在服务方法上；createdBy 取 `SecurityContextHolder … .getName()`；recovery Runner 排序默认）

- [ ] **Step 4: 验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-services/forge-service-exchange && git commit -m "feat(exchange): 任务服务（防重/取消/状态机 @Modifying 迁移/启动恢复）"`

---

### Task 14: 执行器（导入/导出管线）

**Files:**
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/TaskExecutor.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/VirtualThreadTaskExecutor.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeImportRunner.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeExportRunner.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeChunkService.java`
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/service/exchange/app/ExchangeImportRunnerTest.java`

**Interfaces:**
- Consumes: Task 4 `ImportParser/ImportChunkHandler`、Task 5 `ErrorReportWriter/StreamingSheetWriter`、Task 11 `ExchangeFileService`、Task 12/13 全量、`TenantContextHolder`、`ApplicationEventPublisher`
- Produces:
  - `interface TaskExecutor { void submit(ExchangeTaskEntity task); }`
  - `VirtualThreadTaskExecutor`：`Executors.newVirtualThreadPerTaskExecutor()` + `Semaphore(maxConcurrentTasks)`；submit 即 acquire→异步 run→release；吞掉 submit 阶段拒绝（任务留 PENDING 由下轮提交/启动恢复兜底——简化：acquire 非阻塞 tryAcquire，满则任务留 PENDING 并记日志，**不阻塞 Web 线程**）
  - `ExchangeImportRunner.run(String taskId)`：`TenantContextHolder.setTenantId(task.tenantId)` → try { markRunning（0 行受影响=已 CANCELED，退出）→ 读源文件流（ExchangeFileService）→ `ImportParser.parse(..., handler)`（handler：chunk 间隙读状态 CANCELED 即停；UPSERT 模式先 `loadExisting(businessKeys)` 合并 → `ExchangeChunkService.saveChunk`（`@Transactional(REQUIRES_NEW)`，内部 saveBatch）→ `bumpProgress`）→ 错误行聚合 `ErrorReportWriter` → store 错误报告 → `finish(SUCCESS|PARTIAL_SUCCESS)` → publish `ExchangeTaskCompleted` } catch (Exception e) { `finish(FAILED, e.getMessage())` } finally { `TenantContextHolder.clear()` }
  - `ExchangeExportRunner.run(String taskId)`：count（-1 时进度退化行数）→ fetchPage 循环写 `StreamingSheetWriter` → 产物 store → finish → publish
  - `ExchangeChunkService.saveChunk(ImportModel model, List rows)`：REQUIRES_NEW 承载批事务（照 demo `MaintenanceService#createFromEvent` 模式）

- [ ] **Step 1: 写失败测试**（Runner 全状态走查：mock 仓储/文件服务/模型，真 xlsx 字节（复用 platform-excel TestSheets 形态，本模块内建简单 xlsx 工厂），断言 finish 调用参数 PARTIAL_SUCCESS、错误报告已 store、事件已 publish、TTL 已 clear）

```java
package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeTaskCompleted;
import io.github.luckybearbear.forge.service.exchange.domain.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ExchangeImportRunnerTest {

    // fixtures：task(tenantId="t1", modelKey="m")；ImportModel 记录 saveBatch 收到行；
    // repo.markRunning→1, repo.finish→1；fileService 返回 2 合法 + 1 非法标签的 xlsx 字节流

    @Test
    void partialSuccessStoresErrorReportAndPublishesEvent() {
        runner.run("task-1");

        verify(repo).finish(eq("task-1"), eq("PARTIAL_SUCCESS"), eq(3L), eq(2L), eq(1L), isNull(), any());
        verify(fileService).store(any(), startsWith("错误报告"), anyString());
        var evt = eventsCaptor.getValue();
        assertThat(evt).isInstanceOf(ExchangeTaskCompleted.class);
        assertThat(((ExchangeTaskCompleted) evt).successRows()).isEqualTo(2);
        // TTL 清理：runner 结束后 TenantContextHolder.getTenantId() 为 empty
        assertThat(io.github.luckybearbear.forge.platform.security.TenantContextHolder.getTenantId()).isEmpty();
    }
}
```

- [ ] **Step 2: 验证失败** —— Run: `./mvnw -q -pl forge-services/forge-service-exchange test`

- [ ] **Step 3: 实现**（照 Interfaces；progress 节流=每 chunk 一 bump；finish 与事件发布同事务（@Transactional 方法内 publish → AFTER_COMMIT 异步投递，照 TenantService 先例）；错误报告文件名 `"错误报告_" + modelKey + "_" + taskId + ".xlsx"`，产物 `"导出_" + …`）

- [ ] **Step 4: 验证通过** —— 同命令，Expected: PASS

- [ ] **Step 5: Commit** —— `git add forge-services/forge-service-exchange && git commit -m "feat(exchange): 虚拟线程执行器 + 导入/导出管线（REQUIRES_NEW 批事务/进度/错误报告/事件）"`

---

### Task 15: 控制器与全链路集成测试

**Files:**
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/controller/app/ExchangeAppController.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/controller/app/CreateExportRequest.java`
- Create: `forge-services/forge-service-exchange/src/main/java/io/github/luckybearbear/forge/service/exchange/controller/app/ExchangeTaskView.java`
- Test: `forge-services/forge-service-exchange/src/test/java/io/github/luckybearbear/forge/service/exchange/ExchangeFlowIntegrationTest.java`

**Interfaces:**
- Consumes: Task 11-14；`Result`；`@PreAuthorize`
- Produces（前端/接入方契约，端点 8 个——spec §7.1）:
  - `GET /exchange/models`（类级 `@PreAuthorize("hasAuthority('exchange:task:view')")` 仅放行列表/详情/下载；建任务端点方法级覆盖 `exchange:import`/`exchange:export` + service 内模型级双查）
  - `GET /exchange/models/{key}/template` → `ResponseEntity<byte[]>`（inline 附件，`Content-Disposition: attachment; filename*=UTF-8''…`，模板即时生成不落存储）
  - `POST /exchange/imports`（`@RequestParam file + modelKey`；magic number 校验 `50 4B`（zip/xlsx）或 `D0 CF 11 E0`（xls）——非白名单 `EXCH_FILE_REJECTED`；store 源文件 → createImport → executor.submit → `Result<ExchangeTaskView>`）
  - `POST /exchange/exports`（`@RequestBody CreateExportRequest(modelKey)`）
  - `GET /exchange/tasks?type=&status=&page=&size=`
  - `GET /exchange/tasks/{id}`、`PUT /exchange/tasks/{id}/cancel`
  - `GET /exchange/tasks/{id}/files/{fileId}`（`InputStreamResource` 流式 + disposition；文件归属校验：file.task 关联或 404）
  - `record ExchangeTaskView(String id, String type, String modelKey, String status, long processedRows, long successRows, long errorRows, String errorReportFileId, String resultFileId, String errorMessage)` + `from(entity)` 静态工厂

- [ ] **Step 1: 写失败集成测试**（`extends AbstractIntegrationTest`；@SpringBootTest 起最小上下文：本服务 AutoConfiguration + data/security? security 链由测试上下文显式引 `forge-security-starter`? **服务模块测试不引整套 security**——控制器权限走方法安全由消费端激活（照 organization 先例，控制器测试只测 permitAll 路径的 MVC 层）——集成测试直调 service+executor 全链路 + MockMvc 测 template/models 端点（@AutoConfigureMockMvc，addFilters=false））

```java
package io.github.luckybearbear.forge.service.exchange;

import io.github.luckybearbear.forge.platform.test.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import java.io.ByteArrayInputStream;
import static org.assertj.core.api.Assertions.assertThat;

// 上下文：ExchangeServiceAutoConfiguration + storage type=local（base-dir 指向 @TempDir 不便——用默认 tmp）
@SpringBootTest(properties = "forge.storage.type=local")
@TestPropertySource(properties = "forge.exchange.max-concurrent-tasks=2")
class ExchangeFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired io.github.luckybearbear.forge.service.exchange.app.ExchangeTaskService tasks;
    @Autowired io.github.luckybearbear.forge.service.exchange.app.ExchangeModelRegistry registry;
    @Autowired io.github.luckybearbear.forge.service.exchange.app.TaskExecutor executor;
    @Autowired io.github.luckybearbear.forge.service.exchange.app.ExchangeFileService files;

    // 测试内注册一个 ImportModel bean（@TestConfiguration static class，rowType 带 @ExcelSheet，
    // xlsx 构造 helper 直写 2 合法 1 非法）；tenant 上下文：TenantTestSupport 或直接
    // TenantContextHolder.setTenantId("t-test") + @AfterEach clear

    @Test
    void importLifecycle_partialSuccessWithReport() {
        var fid = files.store(new ByteArrayInputStream(xlsxBytes()), "in.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet").getId();
        var task = tasks.createImport("it", fid);
        executor.submit(task); // 同步等待：executor 暴露 awaitCompletion(taskId) 测试辅助（或 Awaitility 轮询 repo）

        var done = tasks.get(task.getId());
        assertThat(done.getStatus().name()).isEqualTo("PARTIAL_SUCCESS");
        assertThat(done.getSuccessRows()).isEqualTo(2);
        assertThat(done.getErrorReportFileId()).isNotNull();
        try (var in = files.readContent(done.getErrorReportFileId())) {
            assertThat(in.readNBytes(2)) // PK 魔数
                    .containsExactly(0x50, 0x4B);
        }
    }
}
```

- [ ] **Step 2: 验证失败** —— Run: `./mvnw -q -pl forge-services/forge-service-exchange test`（无 Docker：skip；有 Docker：红）

- [ ] **Step 3: 实现**（控制器薄层照 OrgUnitAppController；导出端点 `CreateExportRequest` record + `@NotBlank modelKey`；下载端点 content-type 回读 exchange_file 行）

- [ ] **Step 4: 验证通过**（有 Docker 全绿；无 Docker 环境：跑 `-DexcludedGroups=integration` 之外的单元层并如实记录跳过）

Run: `./mvnw -q -pl forge-services/forge-service-exchange test`

- [ ] **Step 5: Commit** —— `git add forge-services/forge-service-exchange && git commit -m "feat(exchange): 8 端点控制器 + 全链路集成测试（PG/Redis/local 存储真容器）"`

---

### Task 16: mold 首接入

**Files:**
- Create: `forge-distributions/forge-demo-app/src/main/resources/db/migration/V202611191200__alter_mold_add_number.sql`
- Create: `forge-distributions/forge-demo-app/src/main/resources/db/migration/V202611191210__seed_mold_exchange_permissions.sql`
- Create: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/exchange/MoldRow.java`
- Create: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/exchange/MoldImportModel.java`
- Create: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/exchange/MoldExportModel.java`
- Create: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/exchange/MoldStatusProvider.java`
- Modify: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/domain/MoldJpaEntity.java`（加 moldNumber 字段）
- Modify: `forge-distributions/forge-demo-app/src/main/java/io/github/luckybearbear/forge/demo/mold/domain/MoldRepository.java`（加 `findByMoldNumberIn`/`pageBy`）
- Modify: `forge-distributions/forge-demo-app/pom.xml`（依赖加 forge-service-exchange、forge-platform-excel）
- Modify: `forge-distributions/forge-demo-app/src/main/resources/application.yaml`（multipart 上限：`spring.servlet.multipart.max-file-size: 20MB/max-request-size: 21MB`）
- Test: `forge-distributions/forge-demo-app/src/test/java/io/github/luckybearbear/forge/demo/mold/exchange/MoldImportModelTest.java`

**Interfaces:**
- Consumes: Task 12 SPI、Task 2/3 注解、mold 现有 domain
- Produces:
  - `MoldRow`：`@ExchangeSheet(key="mold", name="模具")`；字段 `moldNumber(@ExcelProperty("模具编码") @NotBlank @Size(max=64))`、`name(@ExcelProperty("名称") @NotBlank)`、`specification(@ExcelProperty("规格"))`、`status(@ExchangeColumn(optionsProvider="moldStatus") @ExcelProperty("状态"))`——手写访问器
  - `MoldImportModel implements ImportModel<MoldRow>`：meta=`("mold","模具",MoldRow.class,UPSERT,"moldNumber","mold:import")`；loadExisting 经 `repository.findByMoldNumberIn`；saveBatch upsert（存在→更新 name/spec/status，新→插入，status 标签→枚举经 provider 反查）
  - `MoldExportModel implements ExportModel<MoldRow>`：authority `mold:export`；fetchPage 走 `repository.findAll(PageRequest)` 映射
  - `MoldStatusProvider implements ColumnSelectProvider`：options= MoldStatus 枚举值 ↔ 中文标签（IN_USE 在用/RETIRED 退役…以 `MoldStatus` 实际枚举为准）

- [ ] **Step 1: 迁移脚本**（时间戳晚于本仓库全部现有脚本）

```sql
-- V202611191200__alter_mold_add_number.sql
ALTER TABLE mold ADD COLUMN mold_number VARCHAR(64);
CREATE UNIQUE INDEX uk_mold_tenant_number ON mold (tenant_id, mold_number) WHERE deleted = FALSE;
UPDATE mold SET mold_number = id WHERE mold_number IS NULL; -- 存量行回填（demo 数据，id 唯一）

-- V202611191210__seed_mold_exchange_permissions.sql
INSERT INTO auth_permission (id, code, name, type, created_at, version, deleted)
VALUES ('perm-node-mold-import', 'mold:import', '模具-导入', 'BUTTON', now(), 0, FALSE),
       ('perm-node-mold-export', 'mold:export', '模具-导出', 'BUTTON', now(), 0, FALSE);
```

- [ ] **Step 2: 写失败单测**（MoldImportModel upsert：新插入 + 存在更新两分支，repository mock；status 标签→枚举转换）

- [ ] **Step 3: 实现**（实体加字段+访问器；Repository 两方法；三个 exchange 类 + provider；pom 加两依赖——注意 demo-app 依赖坐标已在 BOM）

- [ ] **Step 4: 全量验证**（Modulith 边界不破 + demo 全测试）

Run: `./mvnw -q -pl forge-distributions/forge-demo-app -am verify`
Expected: PASS（ModulithBoundaryTest 的 containsExactly mold/maintenance 不变——exchange 子包在 mold 模块内）

- [ ] **Step 5: Commit** —— `git add forge-distributions/forge-demo-app && git commit -m "feat(demo): mold 首接入引入引出（mold_number 业务键 + 导入导出模型 + 权限种子）"`

---

### Task 17: demo 冒烟、compose MinIO、README

**Files:**
- Test: `forge-distributions/forge-demo-app/src/test/java/io/github/luckybearbear/forge/demo/DemoExchangeFlowIntegrationTest.java`
- Modify: `docker-compose.yml`（minio 服务）
- Modify: `forge-distributions/forge-demo-app/README.md`（curl 演示段）
- Modify: `README.md`（模块导览表：platform-excel/storage-starter/job-starter/service-exchange 状态行）

**Interfaces:**
- Consumes: Task 16 全部 + demo 现有认证流（DemoAuthFlowIntegrationTest 的登录姿势）

- [ ] **Step 1: 写失败冒烟测试**（`extends AbstractIntegrationTest`，`@SpringBootTest` 全应用：登录 mfg-admin 取 token → `GET /app-api/exchange/models/mold/template` 下载模板（断言 PK 魔数+200）→ 造含 1 错误行 xlsx `POST /app-api/exchange/imports`（multipart）→ Awaitility 轮询 `GET /exchange/tasks/{id}` 至 PARTIAL_SUCCESS → 下载错误报告 200 → 未带 token POST → 401）

- [ ] **Step 2: 验证失败** —— Run: `./mvnw -q -pl forge-distributions/forge-demo-app test`（无 Docker skip/有 Docker 红）

- [ ] **Step 3: compose + 文档**

`docker-compose.yml` 追加（profile infra，对齐现有缩进）：

```yaml
  minio:
    image: minio/minio:latest
    profiles: [infra]
    command: server /data --console-address ":9001"
    environment:
      MINIO_ROOT_USER: forge
      MINIO_ROOT_PASSWORD: forge123456
    ports: ["9000:9000", "9001:9001"]
    volumes: [forge-miniodata:/data]
```

（volumes 段加 `forge-miniodata: {}`；README 注明 demo 默认 `forge.storage.type=local` 不依赖 MinIO，连 MinIO 的开关示例：`forge.storage.type=minio` + endpoint `http://localhost:9000` + forge/forge123456 + bucket `forge-exchange`）

demo README 增加"引入引出体验"段（照现有认证体验段风格）：模板下载 → 构造 xlsx → curl -F 导入 → 轮询任务 → 下载错误报告，5 条 curl；根 README 模块导览 4 行状态更新。

- [ ] **Step 4: 全量验证 + 终验**

Run: `./mvnw verify`（全模块，含 Modulith 边界与 CI 同款 web job 无关）
Expected: BUILD SUCCESS；无 Docker 环境容器测试 skipped 属预期（如实记录）

- [ ] **Step 5: Commit** —— `git add docker-compose.yml forge-distributions/forge-demo-app README.md && git commit -m "feat(demo): 引入引出全链路冒烟 + compose MinIO + 文档三处"`

---

## 自审记录（Self-Review）

1. **Spec 覆盖**：§3 模块结构→Task 1；§4 引擎五件（注解/模板/解析/转换/报告）→Task 2-5；§5 存储（接口/local/S3/元数据）→Task 6-7+10-11；§6 任务中心（表/状态机/进度/管线/事件/防重/清理/闭环）→Task 10-14；§7 API/权限/错误码→Task 9/12/13/15；§8 mold→Task 16；§9 能力面（白名单/上限/合并单元格/隐藏 sheet）→Task 3/4/15；§10 测试→各任务 Step 1 + Task 15/17 集成；§11 非目标未实现=符合；§12 风险缓释（门面/坐标）→Task 1/8。**缺口检查**：多租户事件 payload 带 tenantId（Task 9 record 含）；zip 炸弹防护依赖 fesod/POI 默认 `ZipSecureFile` 阈值——**Task 4 实现注记**：不放宽 POI 默认压缩比阈值（代码零改动即默认安全，写进类 javadoc）。
2. **占位扫描**：无 TBD/TODO；版本号 awssdk 一处标注"实施首日核对锁定"为元信息非占位。
3. **类型一致性**：`ExchangeSheetMeta(key,name,rowType,writeMode,businessKey,authority)` 六参在 Task 2/4/12/16 一致；`TaskExecutor.submit(ExchangeTaskEntity)` 在 Task 14/15 一致；错误码枚举名 Task 9 定义与 Task 11/12/13/15 引用一致。
