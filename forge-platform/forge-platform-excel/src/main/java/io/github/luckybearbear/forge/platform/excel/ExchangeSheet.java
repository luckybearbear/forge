package io.github.luckybearbear.forge.platform.excel;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标注 Excel 引入引出的行 POJO：key 为模型唯一标识（任务防重/模板查找），name 为模板页签名。
 * 兼容 FIELD 目标仅为解析容错（字段上误标不应破坏列模型），语义目标始终是行 POJO 类型。
 */
@Target({ElementType.TYPE, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface ExchangeSheet {

    /** 模型键（如 "mold"），全局唯一。 */
    String key();

    /** 模型显示名（如 "模具"），用作模板 sheet 名与错误报告标题。 */
    String name();
}
