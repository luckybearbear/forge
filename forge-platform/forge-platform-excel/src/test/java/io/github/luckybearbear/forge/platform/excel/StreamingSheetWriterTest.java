package io.github.luckybearbear.forge.platform.excel;

import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamingSheetWriterTest {

    @ExchangeSheet(key = "t", name = "T")
    public static class Row { // 同 Task 4：fesod 反射访问，public static + 手写访问器
        @ExcelProperty("编码") String code;
        @ExchangeColumn(optionsProvider = "st") @ExcelProperty("状态") String status;
        public String getCode() { return code; } public void setCode(String v) { code = v; }
        public String getStatus() { return status; } public void setStatus(String v) { status = v; }
    }

    static class StProvider implements ColumnSelectProvider {
        public String getName() { return "st"; }
        public List<ColumnOption> getOptions() {
            return List.of(new ColumnOption("在用", "ENABLED"), new ColumnOption("停用", "DISABLED"));
        }
    }

    @Test
    void writesBatchesIncrementallyWithValueToLabelConversion() throws Exception {
        var out = new ByteArrayOutputStream();
        var writer = new StreamingSheetWriter<Row>(Row.class, out, Map.of("st", new StProvider()));

        var a = new Row(); a.setCode("M01"); a.setStatus("ENABLED");
        var b = new Row(); b.setCode("M02"); b.setStatus("UNKNOWN"); // 无匹配 value：原样写出
        var c = new Row(); c.setCode("M03"); c.setStatus("DISABLED");
        writer.writeBatch(List.of(a));
        writer.writeBatch(List.of(b));
        writer.writeBatch(List.of(c));
        writer.finish();

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getSheetName()).isEqualTo("T");
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("编码");
            assertThat(sheet.getRow(0).getCell(1).getStringCellValue()).isEqualTo("状态");
            assertThat(sheet.getLastRowNum()).isEqualTo(3); // 表头 + 3 数据行（三批增量追加）
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("M01");
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("在用"); // 值→标签
            assertThat(sheet.getRow(2).getCell(1).getStringCellValue()).isEqualTo("UNKNOWN"); // 缺匹配原样
            assertThat(sheet.getRow(3).getCell(1).getStringCellValue()).isEqualTo("停用");
        }
        // 反向转换按 brief 以反射 set 落在行对象上（文档化副作用）
        assertThat(a.getStatus()).isEqualTo("在用");
        assertThat(b.getStatus()).isEqualTo("UNKNOWN");
    }

    @Test
    void rejectsUnregisteredOptionsProvider() {
        var out = new ByteArrayOutputStream();
        assertThatThrownBy(() -> new StreamingSheetWriter<Row>(Row.class, out, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("未注册的下拉选项提供者: st");
    }
}
