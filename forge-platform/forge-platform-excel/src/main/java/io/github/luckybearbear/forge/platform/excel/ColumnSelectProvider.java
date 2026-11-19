package io.github.luckybearbear.forge.platform.excel;

import java.util.List;

/**
 * 下拉选项提供者 SPI：接入方以命名 bean 注册（@ExchangeColumn#optionsProvider 按名引用），
 * 引擎不依赖任何字典服务。
 */
public interface ColumnSelectProvider {

    /** 提供者名，与 @ExchangeColumn#optionsProvider 匹配，亦用作隐藏选项 sheet 名。 */
    String getName();

    /** 下拉选项（label 显示 / value 回存）。 */
    List<ColumnOption> getOptions();
}
