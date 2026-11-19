package io.github.luckybearbear.forge.platform.excel;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

import org.apache.fesod.sheet.annotation.ExcelProperty;

/**
 * 行 POJO 列模型解析：按声明序收集带 @ExcelProperty 的字段组装 {@link ColumnMeta}（表头取
 * 注解首个值，为空回退字段名；@ExchangeColumn 缺省回填默认值），以及行 POJO 级 @ExchangeSheet 读取。
 */
public final class SheetMetaParser {

    private SheetMetaParser() {}

    public static List<ColumnMeta> columns(Class<?> rowType) {
        return Arrays.stream(rowType.getDeclaredFields())
                .filter(field -> field.isAnnotationPresent(ExcelProperty.class))
                .map(SheetMetaParser::toColumnMeta)
                .toList();
    }

    public static ExchangeSheet sheetOf(Class<?> rowType) {
        ExchangeSheet sheet = rowType.getAnnotation(ExchangeSheet.class);
        if (sheet == null) {
            throw new IllegalArgumentException(
                    "行类型缺少 @ExchangeSheet 注解: " + rowType.getName());
        }
        return sheet;
    }

    private static ColumnMeta toColumnMeta(Field field) {
        ExcelProperty property = field.getAnnotation(ExcelProperty.class);
        ExchangeColumn column = field.getAnnotation(ExchangeColumn.class);
        String header = property.value().length > 0 ? property.value()[0] : field.getName();
        return new ColumnMeta(
                field.getName(),
                header,
                column != null ? column.optionsProvider() : "",
                column != null ? column.dictType() : "",
                column != null ? column.maxLength() : 128);
    }
}
