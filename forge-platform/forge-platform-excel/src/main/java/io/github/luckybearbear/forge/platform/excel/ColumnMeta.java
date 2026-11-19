package io.github.luckybearbear.forge.platform.excel;

/**
 * 列元数据：字段名、表头（@ExcelProperty 首个值）及 @ExchangeColumn 声明（缺省回填默认值）。
 */
public record ColumnMeta(
        String field,
        String header,
        String optionsProvider,
        String dictType,
        int maxLength) {
}
