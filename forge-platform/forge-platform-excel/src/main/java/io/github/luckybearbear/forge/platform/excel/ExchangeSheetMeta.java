package io.github.luckybearbear.forge.platform.excel;

/**
 * 引入引出模型元数据：@ExchangeSheet 的行 POJO 信息 + 引入/引出侧接入方（ImportModel/ExportModel）
 * 补充的写入模式、业务键与权限标识。
 */
public record ExchangeSheetMeta(
        String key,
        String name,
        Class<?> rowType,
        WriteMode writeMode,
        String businessKey,
        String authority) {
}
