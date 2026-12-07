package io.github.luckybearbear.forge.service.exchange.spi;

import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import java.util.List;

/**
 * 导出模型 SPI（spec §5.3）：接入方向任务中心声明"一个可导出的行 POJO"的分页读取行为；
 * 执行器按 {@link #fetchPage} 循环驱动 StreamingSheetWriter 增量写出。
 *
 * <p>实现约束同 {@link ImportModel}：行类型须 public；bean 形式注册，按 meta key 索引。
 */
public interface ExportModel<T> {

    /** 模型元数据（语义同 ImportModel#meta；authority 与功能级 exchange:export 双查）。 */
    ExchangeSheetMeta meta();

    /** 分页读取（offset 从 0 起；返回空列表即导出结束）。 */
    List<T> fetchPage(long offset, int limit);

    /** 总行数；缺省 -1 = 未知（进度退化为已写行数）。 */
    default long count() {
        return -1;
    }
}
