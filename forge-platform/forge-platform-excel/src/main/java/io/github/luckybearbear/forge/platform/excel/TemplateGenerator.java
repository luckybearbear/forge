package io.github.luckybearbear.forge.platform.excel;

import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.write.metadata.style.WriteCellStyle;
import org.apache.fesod.sheet.write.metadata.style.WriteFont;
import org.apache.fesod.sheet.write.style.HorizontalCellStyleStrategy;
import org.apache.fesod.sheet.write.style.column.LongestMatchColumnWidthStyleStrategy;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;

/**
 * 导入空模板生成：按行 POJO 列模型写一行表头（加粗 + 灰底），列宽自适应；
 * 声明 optionsProvider 的列挂隐藏选项 sheet 公式引用下拉（作用行 1~2000）。
 */
public final class TemplateGenerator {

    private TemplateGenerator() {}

    public static void generate(Class<?> rowType, List<ColumnSelectProvider> providers, OutputStream out) {
        ExchangeSheet sheet = SheetMetaParser.sheetOf(rowType);
        List<ColumnMeta> columns = SheetMetaParser.columns(rowType);
        Map<String, ColumnSelectProvider> providersByName = providers.stream()
                .collect(Collectors.toUnmodifiableMap(ColumnSelectProvider::getName, Function.identity()));

        Map<Integer, List<ColumnOption>> columnIndexToOptions = new LinkedHashMap<>();
        Map<Integer, String> columnIndexToSheetName = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            ColumnMeta column = columns.get(i);
            if (column.optionsProvider().isEmpty()) {
                continue;
            }
            ColumnSelectProvider provider = providersByName.get(column.optionsProvider());
            if (provider == null) {
                throw new IllegalArgumentException(
                        "未注册的下拉选项提供者: " + column.optionsProvider() + "（列: " + column.field() + "）");
            }
            columnIndexToOptions.put(i, provider.getOptions());
            columnIndexToSheetName.put(i, provider.getName());
        }

        FesodSheet.write(out, rowType)
                .sheet(sheet.name())
                .registerWriteHandler(new SelectSheetWriteHandler(
                        columnIndexToOptions, columnIndexToSheetName, 1, 2000))
                .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())
                .registerWriteHandler(headStyleStrategy())
                .doWrite(List.of());
    }

    private static HorizontalCellStyleStrategy headStyleStrategy() {
        WriteFont headFont = new WriteFont();
        headFont.setBold(true);
        headFont.setFontHeightInPoints((short) 11);
        WriteCellStyle headStyle = new WriteCellStyle();
        headStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.index);
        headStyle.setFillPatternType(FillPatternType.SOLID_FOREGROUND);
        headStyle.setWriteFont(headFont);
        return new HorizontalCellStyleStrategy(headStyle, new WriteCellStyle());
    }
}
