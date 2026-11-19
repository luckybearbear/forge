package io.github.luckybearbear.forge.platform.excel;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;

import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 测试用 xlsx 字节工厂：POI XSSFWorkbook 直写单元格（null 元素 = 留空单元格），
 * 供导入解析（Task 4）与错误报告（Task 5）测试复用。
 */
final class TestSheets {

    private TestSheets() {}

    /** 无合并区的表：一行表头 + 数据行。 */
    static byte[] sheet(String[] headers, String[]... rows) {
        return sheet(null, headers, rows);
    }

    /**
     * 带一个合并区的表。
     *
     * @param merge 合并区 {firstRow, lastRow, firstCol, lastCol}（0 基），null 表示无
     */
    static byte[] sheet(int[] merge, String[] headers, String[]... rows) {
        try (var workbook = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Sheet1");
            writeRow(sheet.createRow(0), headers);
            for (int r = 0; r < rows.length; r++) {
                writeRow(sheet.createRow(r + 1), rows[r]);
            }
            if (merge != null) {
                sheet.addMergedRegion(new CellRangeAddress(merge[0], merge[1], merge[2], merge[3]));
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 解析管线样例：2 行合法（在用/停用）+ 1 行 status 非法标签 + 1 行 code 留空。 */
    static byte[] moldLike() {
        return sheet(
                new String[] {"编码", "状态"},
                new String[] {"M01", "在用"},
                new String[] {"M02", "停用"},
                new String[] {"M03", "随便写"},
                new String[] {null, "在用"});
    }

    private static void writeRow(org.apache.poi.ss.usermodel.Row row, String[] cells) {
        for (int c = 0; c < cells.length; c++) {
            if (cells[c] != null) {
                row.createCell(c).setCellValue(cells[c]);
            }
        }
        if (cells.length == 0) {
            throw new IllegalArgumentException("至少写一个单元格: " + Arrays.toString(cells));
        }
    }
}
