package io.github.luckybearbear.forge.platform.excel;

import java.util.List;

/**
 * 错误报告行：rowIndex 为 Excel 行号（从 1 起，表头占第 1 行，数据从第 2 行开始），
 * messages 为该行全部错误描述（标签转换 / Bean Validation / 模板形态）。
 */
public record RowError(int rowIndex, List<String> messages) {

    public RowError {
        messages = List.copyOf(messages);
    }
}
