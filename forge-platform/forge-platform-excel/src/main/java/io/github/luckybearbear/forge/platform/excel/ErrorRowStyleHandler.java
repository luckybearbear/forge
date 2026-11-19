package io.github.luckybearbear.forge.platform.excel;

import java.util.Map;

import org.apache.fesod.sheet.write.handler.RowWriteHandler;
import org.apache.fesod.sheet.write.handler.context.RowWriteHandlerContext;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;

/**
 * fesod {@link RowWriteHandler}：错误报告行样式——命中行的全部单元格红填充
 * （FillPatternType.SOLID_FOREGROUND + IndexedColors.RED），首列挂批注（行号 + 错误明细）。
 * 红填充样式按 workbook 惰性创建一次并复用（Excel 单工作簿样式数有限）。
 */
public final class ErrorRowStyleHandler implements RowWriteHandler {

    private final Map<Integer, String> rowIndexToMessage;

    private CellStyle errorStyle;

    /**
     * @param rowIndexToMessage 相对数据行索引（0 基，表头后第几行）→ 批注全文
     *                          （如 "第 3 行：错误1；错误2"，行号为导入源表 Excel 行号）
     */
    public ErrorRowStyleHandler(Map<Integer, String> rowIndexToMessage) {
        this.rowIndexToMessage = Map.copyOf(rowIndexToMessage);
    }

    @Override
    public void afterRowDispose(RowWriteHandlerContext context) {
        if (Boolean.TRUE.equals(context.getHead())) {
            return; // 表头行不标红不批注
        }
        String message = rowIndexToMessage.get(context.getRelativeRowIndex());
        if (message == null) {
            return;
        }
        Row row = context.getRow();
        Sheet sheet = row.getSheet();
        Workbook workbook = sheet.getWorkbook();
        if (errorStyle == null) {
            errorStyle = workbook.createCellStyle();
            errorStyle.setFillForegroundColor(IndexedColors.RED.index);
            errorStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        }
        for (int c = 0; c < row.getLastCellNum(); c++) {
            Cell cell = row.getCell(c);
            if (cell != null) {
                cell.setCellStyle(errorStyle);
            }
        }
        attachComment(row, sheet, workbook, message);
    }

    private static void attachComment(Row row, Sheet sheet, Workbook workbook, String message) {
        Cell first = row.getCell(0);
        if (first == null) {
            return; // 首列无单元格（不应发生）：跳过批注，填充仍生效
        }
        Drawing<?> drawing = sheet.createDrawingPatriarch();
        CreationHelper helper = workbook.getCreationHelper();
        ClientAnchor anchor = helper.createClientAnchor();
        anchor.setCol1(first.getColumnIndex());
        anchor.setRow1(row.getRowNum());
        anchor.setCol2(first.getColumnIndex() + 4);
        anchor.setRow2(row.getRowNum() + 4);
        Comment comment = drawing.createCellComment(anchor);
        comment.setString(helper.createRichTextString(message));
        first.setCellComment(comment);
    }
}
