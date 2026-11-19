package io.github.luckybearbear.forge.platform.excel;

import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.fesod.sheet.ExcelWriter;
import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.write.metadata.WriteSheet;

/**
 * 流式增量写出器：持有 fesod {@link ExcelWriter}，{@link #writeBatch(List)} 逐批追加
 * （SXSSF 滑动窗口，内存有界），{@link #finish()} 落盘收尾——批次间不关流、跨批可继续写。
 *
 * <p>值→标签反向转换：声明 optionsProvider 的列在写出前把行对象字段值替换为对应 label
 * （反射 set，直接改动传入的行对象；value 无匹配/非字符串值原样保留）。
 * 产物为完整 .xlsx 字节流，流生命周期归调用方（autoCloseStream=false，finish 只刷出不关流）。
 */
public final class StreamingSheetWriter<T> {

    private final ExcelWriter writer;
    private final WriteSheet writeSheet;
    private final List<OptionsColumn> optionsColumns;
    private boolean finished;

    /**
     * @param providers optionsProvider 名 → 提供者；行类型声明的提供者未注册时抛
     *                  {@link IllegalArgumentException}（与模板/导入侧同文案）
     */
    public StreamingSheetWriter(Class<T> rowType, OutputStream out,
            Map<String, ColumnSelectProvider> providers) {
        ExchangeSheet sheet = SheetMetaParser.sheetOf(rowType);
        this.optionsColumns = resolveOptionsColumns(rowType, SheetMetaParser.columns(rowType), providers);
        this.writer = FesodSheet.write(out, rowType)
                .autoCloseStream(false)
                .build();
        this.writeSheet = FesodSheet.writerSheet(sheet.name())
                .head(rowType)
                .build();
    }

    /** 增量写一批（值→标签转换后追加至当前 sheet），空批/等价空引用批为无操作。 */
    public void writeBatch(List<T> batch) {
        ensureOpen();
        if (batch == null || batch.isEmpty()) {
            return;
        }
        for (T row : batch) {
            convert(row);
        }
        writer.write(batch, writeSheet);
    }

    /** 收尾：写出全部剩余内容并关闭底层 writer（幂等）。 */
    public void finish() {
        if (finished) {
            return;
        }
        finished = true;
        writer.finish();
    }

    private void ensureOpen() {
        if (finished) {
            throw new IllegalStateException("StreamingSheetWriter 已 finish，不可再写");
        }
    }

    private static List<OptionsColumn> resolveOptionsColumns(Class<?> rowType,
            List<ColumnMeta> columns, Map<String, ColumnSelectProvider> providers) {
        List<OptionsColumn> result = new ArrayList<>();
        for (ColumnMeta column : columns) {
            if (column.optionsProvider().isEmpty()) {
                continue;
            }
            ColumnSelectProvider provider = providers.get(column.optionsProvider());
            if (provider == null) {
                throw new IllegalArgumentException(
                        "未注册的下拉选项提供者: " + column.optionsProvider() + "（列: " + column.field() + "）");
            }
            Map<String, String> valueToLabel = provider.getOptions().stream()
                    .collect(Collectors.toUnmodifiableMap(ColumnOption::value, ColumnOption::label));
            result.add(new OptionsColumn(fieldOf(rowType, column.field()), valueToLabel));
        }
        return result;
    }

    private static Field fieldOf(Class<?> rowType, String name) {
        try {
            Field field = rowType.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("行类型缺少列字段: " + name, e);
        }
    }

    private void convert(T row) {
        for (OptionsColumn column : optionsColumns) {
            column.convert(row);
        }
    }

    /** options 列导出转换计划：字段 + value→label 映射（缺匹配原样）。 */
    private record OptionsColumn(Field field, Map<String, String> valueToLabel) {

        void convert(Object row) {
            try {
                if (field.get(row) instanceof String value) {
                    String label = valueToLabel.get(value);
                    if (label != null) {
                        field.set(row, label);
                    }
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("无法访问列字段: " + field.getName(), e);
            }
        }
    }
}
