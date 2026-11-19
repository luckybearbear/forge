package io.github.luckybearbear.forge.platform.excel;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Validator;

import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.enums.CellExtraTypeEnum;
import org.apache.fesod.sheet.event.AnalysisEventListener;
import org.apache.fesod.sheet.metadata.CellExtra;

/**
 * 导入解析管线：fesod SAX 流式逐行读取 → 行 POJO 绑定（@ExcelProperty 列名）→
 * options 列标签→值回写（未匹配 = 行错误"XX取值不合法: 原值"）→ Bean Validation 逐行校验 →
 * 按 chunkSize 分批回调；数据区合并单元格命中行记行错误"请使用标准模板"；
 * 数据行数超出 maxRows 抛 {@link RowLimitExceededException}。
 *
 * <p>时序说明：xlsx 的合并区元数据（mergeCells）位于 sheetData 之后，SAX 解析器在全部
 * 数据行回调完成后才回调 extra(MERGE)，故分批投递在整表分析完成后进行；逐行
 * 绑定/转换/校验仍是流式的，解析器内存占用以数据行数（≤ maxRows）为上界。
 *
 * <p>公式缓存值：fesod 默认读取公式缓存结果，空缓存值表现为空值由必填校验兜底。
 * POI ZipSecureFile 压缩比阈值保持默认，不放宽（zip 炸弹防护）。
 */
public final class ImportParser {

    /** 默认分批大小。 */
    public static final int DEFAULT_CHUNK_SIZE = 500;

    /** 默认数据行数上限。 */
    public static final int DEFAULT_MAX_ROWS = 100000;

    /** 表头行数（TemplateGenerator 生成的模板固定 1 行表头）。 */
    private static final int HEADER_ROW_COUNT = 1;

    private final int chunkSize;
    private final int maxRows;

    /**
     * 以默认 chunkSize=500、maxRows=100000 解析（便捷入口）。
     * 注意：lambda 实参不参与 T 推断，需显式类型见证，如 {@code ImportParser.<Row>parse(...)}。
     */
    public static <T> void parse(InputStream in, ExchangeSheetMeta meta,
            List<ColumnSelectProvider> providers, Validator validator,
            ImportChunkHandler<T> handler) {
        new ImportParser().parseRows(in, meta, providers, validator, handler);
    }

    public ImportParser() {
        this(DEFAULT_CHUNK_SIZE, DEFAULT_MAX_ROWS);
    }

    /**
     * @param chunkSize 分批投递大小（≥ 1）
     * @param maxRows   数据行数上限（≥ 1），超出抛 {@link RowLimitExceededException}
     */
    public ImportParser(int chunkSize, int maxRows) {
        if (chunkSize < 1) {
            throw new IllegalArgumentException("chunkSize 必须 >= 1: " + chunkSize);
        }
        if (maxRows < 1) {
            throw new IllegalArgumentException("maxRows 必须 >= 1: " + maxRows);
        }
        this.chunkSize = chunkSize;
        this.maxRows = maxRows;
    }

    /**
     * 解析并分批回调。validator 传 null 表示跳过 Bean Validation（仅框架内部/测试场景）。
     *
     * @throws RowLimitExceededException 数据行数超出 maxRows
     * @throws IllegalArgumentException  行类型声明的 optionsProvider 未在 providers 中注册
     */
    @SuppressWarnings("unchecked")
    public <T> void parseRows(InputStream in, ExchangeSheetMeta meta,
            List<ColumnSelectProvider> providers, Validator validator,
            ImportChunkHandler<T> handler) {
        List<OptionsColumn> optionsColumns = resolveOptionsColumns(meta.rowType(),
                SheetMetaParser.columns(meta.rowType()), providers);
        var listener = new RowListener<>(optionsColumns, validator, handler, chunkSize, maxRows);
        try {
            FesodSheet.read(in, (Class<T>) meta.rowType(), listener)
                    .extraRead(CellExtraTypeEnum.MERGE)
                    .sheet()
                    .headRowNumber(HEADER_ROW_COUNT)
                    .doRead();
        } catch (RuntimeException e) {
            throw unwrapRowLimit(e);
        }
    }

    private static List<OptionsColumn> resolveOptionsColumns(Class<?> rowType,
            List<ColumnMeta> columns, List<ColumnSelectProvider> providers) {
        Map<String, ColumnSelectProvider> providersByName = providers.stream()
                .collect(Collectors.toUnmodifiableMap(ColumnSelectProvider::getName, Function.identity()));
        List<OptionsColumn> result = new ArrayList<>();
        for (ColumnMeta column : columns) {
            if (column.optionsProvider().isEmpty()) {
                continue;
            }
            ColumnSelectProvider provider = providersByName.get(column.optionsProvider());
            if (provider == null) {
                throw new IllegalArgumentException(
                        "未注册的下拉选项提供者: " + column.optionsProvider() + "（列: " + column.field() + "）");
            }
            Map<String, String> labelToValue = provider.getOptions().stream()
                    .collect(Collectors.toUnmodifiableMap(ColumnOption::label, ColumnOption::value));
            result.add(new OptionsColumn(fieldOf(rowType, column.field()), column.header(), labelToValue));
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

    /** fesod 可能将监听器抛出的异常包装为 ExcelAnalysisException，此处还原行数上限异常。 */
    private static RuntimeException unwrapRowLimit(RuntimeException e) {
        for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof RowLimitExceededException limit) {
                return limit;
            }
        }
        return e;
    }

    /** 数据行数超出上限（maxRows）。 */
    public static class RowLimitExceededException extends RuntimeException {

        public RowLimitExceededException(String message) {
            super(message);
        }
    }

    /** options 列转换计划：字段 + 表头 + label→value 映射。 */
    private record OptionsColumn(Field field, String header, Map<String, String> labelToValue) {

        void convert(Object row, List<String> errors) {
            try {
                if (field.get(row) instanceof String label && !label.isBlank()) {
                    String value = labelToValue.get(label);
                    if (value != null) {
                        field.set(row, value);
                    } else {
                        errors.add(header + "取值不合法: " + label);
                    }
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("无法访问列字段: " + field.getName(), e);
            }
        }
    }

    private static final class RowListener<T> extends AnalysisEventListener<T> {

        private final List<OptionsColumn> optionsColumns;
        private final Validator validator;
        private final ImportChunkHandler<T> handler;
        private final int chunkSize;
        private final int maxRows;

        private final List<RowResult<T>> results = new ArrayList<>();
        private int rowCount;

        RowListener(List<OptionsColumn> optionsColumns, Validator validator,
                ImportChunkHandler<T> handler, int chunkSize, int maxRows) {
            this.optionsColumns = optionsColumns;
            this.validator = validator;
            this.handler = handler;
            this.chunkSize = chunkSize;
            this.maxRows = maxRows;
        }

        @Override
        public void invoke(T row, AnalysisContext context) {
            int rowIndex = context.readRowHolder().getRowIndex(); // 0 基，0 = 表头
            if (++rowCount > maxRows) {
                throw new RowLimitExceededException(
                        "数据行数超出上限 " + maxRows + "（Excel 第 " + (rowIndex + 1) + " 行）");
            }
            List<String> errors = new ArrayList<>();
            for (OptionsColumn column : optionsColumns) {
                column.convert(row, errors);
            }
            if (validator != null) {
                validator.validate(row).forEach(violation -> errors.add(violation.getMessage()));
            }
            results.add(new RowResult<>(rowIndex + 1, row, errors.isEmpty(), errors));
        }

        @Override
        public void extra(CellExtra extra, AnalysisContext context) {
            if (extra.getType() != CellExtraTypeEnum.MERGE) {
                return;
            }
            for (int i = 0; i < results.size(); i++) {
                RowResult<T> result = results.get(i);
                int dataRowIndex = result.rowIndex() - 1;
                if (dataRowIndex >= HEADER_ROW_COUNT
                        && dataRowIndex >= extra.getFirstRowIndex()
                        && dataRowIndex <= extra.getLastRowIndex()) {
                    List<String> errors = new ArrayList<>(result.errors());
                    errors.add("请使用标准模板");
                    results.set(i, new RowResult<>(result.rowIndex(), result.row(), false, errors));
                }
            }
        }

        @Override
        public void doAfterAllAnalysed(AnalysisContext context) {
            for (int i = 0; i < results.size(); i += chunkSize) {
                int end = Math.min(i + chunkSize, results.size());
                if (!handler.onChunk(List.copyOf(results.subList(i, end)))) {
                    return; // 协作式取消：不再投递后续分批
                }
            }
        }
    }
}
