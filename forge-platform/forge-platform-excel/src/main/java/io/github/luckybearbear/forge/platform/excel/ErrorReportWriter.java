package io.github.luckybearbear.forge.platform.excel;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.fesod.sheet.FesodSheet;

/**
 * 导入错误报告生成：把 {@link RowResult} 错误行原样回写为完整 .xlsx（列结构与模板一致，
 * 不插行号列），命中行整行红填充，首列批注为 "第 N 行：错误1；错误2"（N 为导入源表
 * Excel 行号，多错误以"；"连接）。产物为字节流，落存储由调用方负责。
 */
public final class ErrorReportWriter {

    private ErrorReportWriter() {}

    /**
     * @param rowType 行 POJO 类型（列结构 = 报告列结构）
     * @param errors  导入解析产出的错误行集合（按源表顺序原样回写；无 errors 的行集生成仅表头的报告）
     * @param out     报告写出的目标流
     */
    public static void write(Class<?> rowType, List<RowResult<?>> errors, OutputStream out) {
        ExchangeSheet sheet = SheetMetaParser.sheetOf(rowType);
        Map<Integer, String> messages = new HashMap<>();
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < errors.size(); i++) {
            RowResult<?> result = errors.get(i);
            rows.add(result.row());
            if (!result.errors().isEmpty()) {
                messages.put(i, "第 " + result.rowIndex() + " 行：" + String.join("；", result.errors()));
            }
        }
        FesodSheet.write(out, rowType)
                .sheet(sheet.name())
                .registerWriteHandler(new ErrorRowStyleHandler(messages))
                .doWrite(rows);
    }
}
