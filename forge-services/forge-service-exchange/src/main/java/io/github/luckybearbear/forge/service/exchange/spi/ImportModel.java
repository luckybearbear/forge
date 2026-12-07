package io.github.luckybearbear.forge.service.exchange.spi;

import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 导入模型 SPI（spec §5.3）：接入方向任务中心声明"一个可导入的行 POJO"的元数据与落库行为。
 * 实现类声明为 Spring bean 即完成注册（{@code ExchangeModelRegistry} 按 {@link #meta()} 的
 * key 索引），apps 依赖本模块 spi 包即可接入——引擎（platform-excel）保持纯库不感知注册表。
 *
 * <p>实现约束：行类型须为 public（fesod newInstance 反射绑定，T4 裁定）；{@link #saveBatch}
 * 由任务中心执行器在 REQUIRES_NEW 批事务内调用，实现只做纯落库、不自行开事务。
 */
public interface ImportModel<T> {

    /** 模型元数据：key 全局唯一（模板查找/任务防重）、name 为模板页签名、businessKey 驱动
     * UPSERT 合并、authority 为模型级权限码（与功能级 exchange:import 双查）。 */
    ExchangeSheetMeta meta();

    /** 按业务键批量加载存量行（key=业务键值），供 UPSERT 合并判断；INSERT_ONLY 模式可返回空 Map。 */
    Map<String, T> loadExisting(Collection<String> keys);

    /** 批量落库（chunk 粒度，默认 500 行/批）。 */
    void saveBatch(List<T> rows);
}
