package io.github.luckybearbear.forge.demo.mold.exchange;

import io.github.luckybearbear.forge.platform.excel.ExchangeColumn;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheet;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.apache.fesod.sheet.annotation.ExcelProperty;

/**
 * 模具引入引出行 POJO（Task 16 首接入）：@ExchangeSheet 声明模型身份（key="mold"，模板页名"模具"），
 * @ExcelProperty 绑定列头；status 为 options 列——导入侧引擎按 moldStatus 提供者做 标签→值 回写
 * （未匹配即行错误），导出侧做 值→标签 反转换，本类只持有字符串（值形态 = 枚举名）。
 *
 * <p>public 类 + 显式无参构造 + 手写访问器（T4 裁定：fesod newInstance 反射绑定；本仓无 Lombok）。
 */
@ExchangeSheet(key = "mold", name = "模具")
public class MoldRow {

    @ExcelProperty("模具编码")
    @NotBlank
    @Size(max = 64)
    private String moldNumber;

    @ExcelProperty("名称")
    @NotBlank
    private String name;

    @ExcelProperty("规格")
    private String specification;

    @ExchangeColumn(optionsProvider = "moldStatus")
    @ExcelProperty("状态")
    private String status;

    public MoldRow() {} // fesod newInstance 反射绑定（T4 裁定）

    public MoldRow(String moldNumber, String name, String specification, String status) {
        this.moldNumber = moldNumber;
        this.name = name;
        this.specification = specification;
        this.status = status;
    }

    public String getMoldNumber() { return moldNumber; }

    public void setMoldNumber(String moldNumber) { this.moldNumber = moldNumber; }

    public String getName() { return name; }

    public void setName(String name) { this.name = name; }

    public String getSpecification() { return specification; }

    public void setSpecification(String specification) { this.specification = specification; }

    public String getStatus() { return status; }

    public void setStatus(String status) { this.status = status; }
}
