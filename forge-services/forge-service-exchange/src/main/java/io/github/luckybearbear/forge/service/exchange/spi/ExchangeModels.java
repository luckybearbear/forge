package io.github.luckybearbear.forge.service.exchange.spi;

import io.github.luckybearbear.forge.platform.excel.ColumnSelectProvider;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * SPI 侧静态工具：下拉选项提供者 bean 列表 → 按 {@link ColumnSelectProvider#getName()} 索引的
 * 只读 Map（供 StreamingSheetWriter 等按名寻址）。同名重复视为接入方装配错误，抛
 * {@link IllegalStateException}。
 */
public final class ExchangeModels {

    private ExchangeModels() {}

    public static Map<String, ColumnSelectProvider> providers(List<ColumnSelectProvider> beans) {
        return beans.stream()
                .collect(Collectors.toUnmodifiableMap(ColumnSelectProvider::getName, Function.identity()));
    }
}
