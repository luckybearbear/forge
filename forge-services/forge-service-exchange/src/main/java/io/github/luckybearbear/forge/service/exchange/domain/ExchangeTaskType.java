package io.github.luckybearbear.forge.service.exchange.domain;

/** 任务方向（spec §5.3）：IMPORT=导入（上传 Excel 落库），EXPORT=导出（查询结果出 Excel）。 */
public enum ExchangeTaskType {
    IMPORT,
    EXPORT
}
