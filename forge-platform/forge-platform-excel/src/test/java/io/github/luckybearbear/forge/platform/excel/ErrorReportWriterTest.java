package io.github.luckybearbear.forge.platform.excel;

import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class ErrorReportWriterTest {

    @ExchangeSheet(key = "t", name = "T")
    public static class Row { // 同 Task 4：fesod 反射访问，public static + 手写访问器
        @ExcelProperty("编码") String code;
        @ExchangeColumn(optionsProvider = "st") @ExcelProperty("状态") String status;
        public String getCode() { return code; } public void setCode(String v) { code = v; }
        public String getStatus() { return status; } public void setStatus(String v) { status = v; }
    }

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
            assertThat(first.getCellComment().getString().getString())
                    .isEqualTo("第 2 行：状态取值不合法: BAD"); // 行号在批注首部
            assertThat(first.getCellStyle().getFillForegroundColorColor()).isNotNull(); // 标红
        }
    }

    @Test
    void keepsTemplateColumnsAndJoinsMultipleErrorsPerRow() throws Exception {
        var r1 = new Row(); r1.setCode("M-1"); r1.setStatus("BAD");
        var r2 = new Row(); r2.setCode("M-2"); r2.setStatus("WEIRD");
        var out = new ByteArrayOutputStream();
        ErrorReportWriter.write(Row.class, List.of(
                new RowResult<Row>(3, r1, false, List.of("状态取值不合法: BAD")),
                new RowResult<Row>(5, r2, false, List.of("编码不能为空", "状态取值不合法: WEIRD"))), out);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet sheet = wb.getSheetAt(0);
            // 报告列与模板一致（表头同模板），不插行号列
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("编码");
            assertThat(sheet.getRow(0).getCell(1).getStringCellValue()).isEqualTo("状态");
            assertThat(sheet.getLastRowNum()).isEqualTo(2); // 表头 + 2 错误行
            // 错误行数据原样回写（不做值→标签正向转换）
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("M-1");
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("BAD");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("M-2");
            // 多错误以"；"连接，行号取导入源表行号
            assertThat(sheet.getRow(2).getCell(0).getCellComment().getString().getString())
                    .isEqualTo("第 5 行：编码不能为空；状态取值不合法: WEIRD");
            // 整行红填充：非首列同样着色
            assertThat(sheet.getRow(1).getCell(1).getCellStyle().getFillForegroundColorColor()).isNotNull();
            assertThat(sheet.getRow(2).getCell(1).getCellStyle().getFillForegroundColorColor()).isNotNull();
            // 非错误单元格无批注（表头）
            assertThat(sheet.getRow(0).getCell(0).getCellComment()).isNull();
        }
    }
}
