package io.github.luckybearbear.forge.platform.excel;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImportParserTest {

    @ExchangeSheet(key = "t", name = "T")
    public static class Row { // fesod ModelBuildEventListener 用 Class.newInstance() 实例化，行 POJO 需 public
        @ExcelProperty("编码") @NotBlank String code;
        @ExchangeColumn(optionsProvider = "st") @ExcelProperty("状态") String status;
        // getter/setter 手写（无 Lombok）：code/status 两对
        public String getCode() { return code; } public void setCode(String v) { code = v; }
        public String getStatus() { return status; } public void setStatus(String v) { status = v; }
    }

    static class Provider implements ColumnSelectProvider {
        public String getName() { return "st"; }
        public List<ColumnOption> getOptions() {
            return List.of(new ColumnOption("在用", "ENABLED"), new ColumnOption("停用", "DISABLED"));
        }
    }

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private static ExchangeSheetMeta meta() {
        return new ExchangeSheetMeta("t", "T", Row.class, WriteMode.UPSERT, "code", "t:import");
    }

    private static List<RowResult<Row>> parse(byte[] xlsx) {
        var collected = new ArrayList<RowResult<Row>>();
        ImportParser.<Row>parse(new ByteArrayInputStream(xlsx), // 隐式 lambda 不参与 T 推断，需显式见证
                new ExchangeSheetMeta("t", "T", Row.class, WriteMode.UPSERT, "code", "t:import"),
                List.of(new Provider()),
                Validation.buildDefaultValidatorFactory().getValidator(),
                chunk -> { collected.addAll(chunk); return false; });
        return collected;
    }

    @Test
    void bindsValidatesAndConvertsLabelToValue() {
        var results = parse(TestSheets.moldLike()); // 2 合法 + 1 非法标签 + 1 空编码
        assertThat(results).hasSize(4);
        assertThat(results.get(0).row().getStatus()).isEqualTo("ENABLED"); // 标签→值
        assertThat(results.get(1).valid()).isTrue();
        assertThat(results.get(2).valid()).isFalse();                    // 非法标签
        assertThat(results.get(3).valid()).isFalse();                    // @NotBlank 违反
    }

    @Test
    void reportsExcelRowNumbersAndErrorDetails() {
        var results = parse(TestSheets.moldLike());
        assertThat(results).extracting(RowResult::rowIndex).containsExactly(2, 3, 4, 5);
        assertThat(results.get(0).row().getStatus()).isEqualTo("ENABLED");
        assertThat(results.get(1).row().getStatus()).isEqualTo("DISABLED");
        assertThat(results.get(2).errors()).anyMatch(e -> e.contains("状态取值不合法"));
        assertThat(results.get(2).row().getStatus()).isEqualTo("随便写"); // 未匹配不回写
        assertThat(results.get(3).errors()).isNotEmpty();
    }

    @Test
    void deliversChunksOfConfiguredSizeAndStopsOnCancelProbe() {
        var xlsx = TestSheets.moldLike();
        var all = new ArrayList<List<RowResult<Row>>>();
        ImportChunkHandler<Row> consume = chunk -> { all.add(chunk); return true; };
        new ImportParser(2, 100).parseRows(new ByteArrayInputStream(xlsx),
                meta(), List.of(new Provider()), VALIDATOR, consume);
        assertThat(all).hasSize(2);
        assertThat(all.get(0)).hasSize(2);
        assertThat(all.get(1)).hasSize(2);

        var cancelled = new ArrayList<List<RowResult<Row>>>();
        ImportChunkHandler<Row> cancelAfterFirst = chunk -> { cancelled.add(chunk); return false; };
        new ImportParser(2, 100).parseRows(new ByteArrayInputStream(xlsx),
                meta(), List.of(new Provider()), VALIDATOR, cancelAfterFirst); // 首批后请求停止
        assertThat(cancelled).hasSize(1);
        assertThat(cancelled.get(0)).hasSize(2);
    }

    @Test
    void throwsRowLimitExceededBeyondMaxRows() {
        var xlsx = TestSheets.moldLike(); // 4 行
        assertThatThrownBy(() -> new ImportParser(500, 3).parseRows(
                new ByteArrayInputStream(xlsx), meta(), List.of(new Provider()), VALIDATOR,
                chunk -> true))
                .isInstanceOf(ImportParser.RowLimitExceededException.class);
    }

    @Test
    void rejectsDataRowsCoveredByMergeButToleratesHeaderMerge() {
        byte[] dataMerged = TestSheets.sheet(new int[] {1, 2, 0, 0}, // A2:A3 纵向合并，命中前两行数据
                new String[] {"编码", "状态"},
                new String[] {"M01", "在用"},
                new String[] {null, "停用"});
        var merged = new ArrayList<RowResult<Row>>();
        ImportChunkHandler<Row> collect = chunk -> { merged.addAll(chunk); return false; };
        ImportParser.parse(new ByteArrayInputStream(dataMerged), meta(), List.of(new Provider()),
                VALIDATOR, collect);
        assertThat(merged).hasSize(2);
        assertThat(merged.get(0).valid()).isFalse();
        assertThat(merged.get(1).valid()).isFalse();
        assertThat(merged.get(0).errors()).contains("请使用标准模板");
        assertThat(merged.get(1).errors()).contains("请使用标准模板");

        byte[] headerMerged = TestSheets.sheet(new int[] {0, 0, 0, 1}, // A1:B1 仅表头合并
                new String[] {"编码", "状态"},
                new String[] {"M01", "在用"});
        var tolerated = new ArrayList<RowResult<Row>>();
        ImportChunkHandler<Row> collectAll = chunk -> { tolerated.addAll(chunk); return false; };
        ImportParser.parse(new ByteArrayInputStream(headerMerged), meta(), List.of(new Provider()),
                VALIDATOR, collectAll);
        assertThat(tolerated).hasSize(1);
        assertThat(tolerated.get(0).valid()).isTrue();
    }

    @Test
    void rejectsMissingOptionsProviderAsWiringError() {
        assertThatThrownBy(() -> ImportParser.parse(
                new ByteArrayInputStream(TestSheets.moldLike()), meta(), List.of(),
                VALIDATOR, chunk -> true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("st");
    }
}
