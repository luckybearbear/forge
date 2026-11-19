package io.github.luckybearbear.forge.platform.excel;

import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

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

    @ExchangeSheet(key = "q", name = "Q")
    static class QuoteRow {
        @ExchangeColumn(optionsProvider = "it's st") @ExcelProperty("状态") String status;
    }

    static class QuoteProvider implements ColumnSelectProvider {
        public String getName() { return "it's st"; }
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
            assertThat(wb.isSheetHidden(wb.getSheetIndex(hidden))).isTrue();
            assertThat(hidden.getRow(0).getCell(0).getStringCellValue()).isEqualTo("在用");
            assertThat(main.getDataValidations()).isNotEmpty(); // 公式引用下拉已挂
        }
    }

    @Test
    void escapesSingleQuoteInProviderNameInsideDataValidationFormula() throws Exception {
        var out = new ByteArrayOutputStream();
        TemplateGenerator.generate(QuoteRow.class, List.of(new QuoteProvider()), out);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet main = wb.getSheetAt(0);
            Sheet hidden = wb.getSheet("it's st"); // 隐藏 sheet 用原名建
            assertThat(hidden).isNotNull();
            assertThat(wb.isSheetHidden(wb.getSheetIndex(hidden))).isTrue();
            var validations = main.getDataValidations();
            assertThat(validations).hasSize(1);
            // 公式引用处单引号转义为两个，否则 Excel 报"不可读内容"
            assertThat(validations.get(0).getValidationConstraint().getFormula1())
                    .isEqualTo("'it''s st'!$A$1:$A$2");
        }
    }
}
