package io.github.luckybearbear.forge.platform.excel;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.fesod.sheet.write.handler.SheetWriteHandler;
import org.apache.fesod.sheet.write.handler.context.SheetWriteHandlerContext;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddressList;

/**
 * fesod {@link SheetWriteHandler}：为声明了下拉选项的列建隐藏选项 sheet（一 provider 一 sheet，
 * 一行一 label）并以公式引用挂数据验证——绕开显式列表 255 字符限制；默认作用行 1~2000。
 *
 * <p>隐藏 sheet 名优先取 provider 名（{@link #SelectSheetWriteHandler(Map, Map, int, int)}，
 * 多列共享同一 provider 时复用同一隐藏 sheet）；未提供名字时按 "select_&lt;列号&gt;" 派生。
 */
public final class SelectSheetWriteHandler implements SheetWriteHandler {

    private final Map<Integer, List<ColumnOption>> columnIndexToOptions;
    private final Map<Integer, String> columnIndexToSheetName;
    private final int firstRow;
    private final int lastRow;

    /**
     * 隐藏 sheet 名按 "select_&lt;列号&gt;" 派生（每列独立 sheet）。
     */
    public SelectSheetWriteHandler(Map<Integer, List<ColumnOption>> columnIndexToOptions,
            int firstRow, int lastRow) {
        this(columnIndexToOptions,
                columnIndexToOptions.keySet().stream()
                        .collect(Collectors.toMap(colIdx -> colIdx, colIdx -> "select_" + colIdx)),
                firstRow, lastRow);
    }

    /**
     * @param columnIndexToSheetName 列号 → 隐藏 sheet 名（= provider 名）；同名即复用同一隐藏 sheet
     */
    public SelectSheetWriteHandler(Map<Integer, List<ColumnOption>> columnIndexToOptions,
            Map<Integer, String> columnIndexToSheetName, int firstRow, int lastRow) {
        this.columnIndexToOptions = Map.copyOf(columnIndexToOptions);
        this.columnIndexToSheetName = Map.copyOf(columnIndexToSheetName);
        this.firstRow = firstRow;
        this.lastRow = lastRow;
    }

    @Override
    public void afterSheetCreate(SheetWriteHandlerContext context) {
        Workbook workbook = context.getWriteWorkbookHolder().getWorkbook();
        Sheet sheet = context.getWriteSheetHolder().getSheet();
        DataValidationHelper helper = sheet.getDataValidationHelper();
        Map<String, String> sheetNameToFormula = new HashMap<>();
        columnIndexToOptions.forEach((colIdx, options) -> {
            if (options.isEmpty()) {
                return; // 无选项不挂验证
            }
            String hiddenName = columnIndexToSheetName.getOrDefault(colIdx, "select_" + colIdx);
            String formula = sheetNameToFormula.computeIfAbsent(hiddenName,
                    // 公式引用处单引号需转义为两个（Excel 语法），createSheet 仍用原名
                    name -> "'" + name.replace("'", "''") + "'!$A$1:$A$" + writeHiddenSheet(workbook, name, options));
            DataValidationConstraint constraint = helper.createFormulaListConstraint(formula);
            sheet.addValidationData(helper.createValidation(constraint,
                    new CellRangeAddressList(firstRow, lastRow, colIdx, colIdx)));
        });
    }

    private static int writeHiddenSheet(Workbook workbook, String name, List<ColumnOption> options) {
        Sheet hidden = workbook.createSheet(name);
        for (int i = 0; i < options.size(); i++) {
            Row row = hidden.createRow(i);
            row.createCell(0).setCellValue(options.get(i).label());
        }
        workbook.setSheetHidden(workbook.getSheetIndex(hidden), true);
        return options.size();
    }
}
