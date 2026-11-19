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
