package io.github.luckybearbear.forge.platform.excel;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 列级补充元数据：在 fesod {@code @ExcelProperty}（列名绑定）之上声明下拉选项来源与写入约束；
 * 全部属性可缺省，缺省即无该行为。
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ExchangeColumn {

    /** 下拉选项提供者名（对应 ColumnSelectProvider#getName()），空串表示无下拉。 */
    String optionsProvider() default "";

    /** 字典类型键（供字典双向转换），空串表示非字典列。 */
    String dictType() default "";

    /** 单元格文本最大长度（导出模板提示/导入预校验用）。 */
    int maxLength() default 128;
}
