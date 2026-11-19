package io.github.luckybearbear.forge.platform.excel;

import java.util.List;

/**
 * 单行导入解析结果：rowIndex 为 Excel 行号（从 1 起，数据从第 2 行开始）；
 * valid = 标签转换与 Bean Validation（如启用）均通过；errors 为全部错误描述，
 * row 已应用标签→值回写（未匹配标签保留原值）。
 */
public record RowResult<T>(int rowIndex, T row, boolean valid, List<String> errors) {

    public RowResult {
        errors = List.copyOf(errors);
    }
}
