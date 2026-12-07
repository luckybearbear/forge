package io.github.luckybearbear.forge.demo.mold.exchange;

import io.github.luckybearbear.forge.contract.mold.MoldStatus;
import io.github.luckybearbear.forge.platform.excel.ColumnOption;
import io.github.luckybearbear.forge.platform.excel.ColumnSelectProvider;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 模具状态下拉选项提供者（Task 16）：模板/导入/导出三侧共用的唯一标签字典——value 固定为
 * {@link MoldStatus} 枚举名（导入解析回存后的行字段即值形态），label 为中文展示。
 */
@Component
public class MoldStatusProvider implements ColumnSelectProvider {

    static final List<ColumnOption> OPTIONS = List.of(
            new ColumnOption("在用", MoldStatus.IN_SERVICE.name()),
            new ColumnOption("维修中", MoldStatus.UNDER_MAINTENANCE.name()),
            new ColumnOption("退役", MoldStatus.RETIRED.name()));

    @Override
    public String getName() {
        return "moldStatus";
    }

    @Override
    public List<ColumnOption> getOptions() {
        return OPTIONS;
    }
}
