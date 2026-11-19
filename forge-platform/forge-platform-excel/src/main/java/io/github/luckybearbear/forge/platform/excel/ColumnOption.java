package io.github.luckybearbear.forge.platform.excel;

/**
 * 下拉选项键值对：label 供模板下拉/导出显示，value 供导入解析回存。
 */
public record ColumnOption(String label, String value) {
}
