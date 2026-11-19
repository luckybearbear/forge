package io.github.luckybearbear.forge.platform.excel;

/** 导入落库写入模式：UPSERT 按业务键合并，INSERT_ONLY 仅新增（命中即行错误）。 */
public enum WriteMode {

    UPSERT,

    INSERT_ONLY
}
