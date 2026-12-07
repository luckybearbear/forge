package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.excel.ColumnSelectProvider;
import io.github.luckybearbear.forge.platform.excel.ExchangeColumn;
import io.github.luckybearbear.forge.service.exchange.spi.ExchangeModels;
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 引入引出模型注册表（spec §5.3）：按 {@code meta().key()} 索引全部 ImportModel/ExportModel
 * bean（接入方实现 spi 包接口并声明为 bean 即完成注册），并集中持有 ColumnSelectProvider bean，
 * 供模板生成/导入解析按行类型反射发现（{@link #providersOf(Class)}）。
 *
 * <p><b>不变式</b>：同侧重复 key（两个 ImportModel 或两个 ExportModel 共用 key）在构造期抛
 * {@link IllegalStateException} 快失败；导入/导出为两个独立命名空间——同一业务模型（如 mold）
 * 双侧注册同 key 是预期形态。未注册 key 的查找抛 {@link BusinessException}
 * （EXCH-0400，{@code ExchangeErrorCodes#EXCH_MODEL_NOT_FOUND}）。
 */
@Component
public class ExchangeModelRegistry {

    /** 模型列表条目（GET /exchange/models 视图）：type 取 {@code "IMPORT"/"EXPORT"}。 */
    public record ModelSummary(String key, String name, String type) {}

    private static final String TYPE_IMPORT = "IMPORT";
    private static final String TYPE_EXPORT = "EXPORT";

    private final Map<String, ImportModel<?>> importModels;
    private final Map<String, ExportModel<?>> exportModels;
    private final Map<String, ColumnSelectProvider> selectProviders;

    /** Spring 装配构造器：接入方 SPI bean 全量注入（无实现时注入空列表）。 */
    @Autowired
    public ExchangeModelRegistry(List<ImportModel<?>> importModels, List<ExportModel<?>> exportModels,
            List<ColumnSelectProvider> selectProviders) {
        this.importModels = indexBy(TYPE_IMPORT, importModels, model -> model.meta().key());
        this.exportModels = indexBy(TYPE_EXPORT, exportModels, model -> model.meta().key());
        this.selectProviders = ExchangeModels.providers(selectProviders);
    }

    /** 直构便捷构造器（测试/无下拉提供者场景），语义与装配构造器一致。 */
    public ExchangeModelRegistry(List<ImportModel<?>> importModels, List<ExportModel<?>> exportModels) {
        this(importModels, exportModels, List.of());
    }

    /** 按模型 key 取导入模型；未注册抛 EXCH-0400（HTTP 400，尾号语义，T13 挂载）。 */
    public ImportModel<?> importModel(String key) {
        ImportModel<?> model = importModels.get(key);
        if (model == null) {
            throw BusinessException.of(ExchangeErrorCodes.EXCH_MODEL_NOT_FOUND, key).withHttpStatus(400);
        }
        return model;
    }

    /** 按模型 key 取导出模型；未注册抛 EXCH-0400（HTTP 400，尾号语义，T13 挂载）。 */
    public ExportModel<?> exportModel(String key) {
        ExportModel<?> model = exportModels.get(key);
        if (model == null) {
            throw BusinessException.of(ExchangeErrorCodes.EXCH_MODEL_NOT_FOUND, key).withHttpStatus(400);
        }
        return model;
    }

    /** 全量模型（key 升序；同 key 时 IMPORT 在前、EXPORT 在后），供模型列表端点。 */
    public List<ModelSummary> list() {
        List<ModelSummary> summaries = new ArrayList<>();
        importModels.forEach((key, model) ->
                summaries.add(new ModelSummary(key, model.meta().name(), TYPE_IMPORT)));
        exportModels.forEach((key, model) ->
                summaries.add(new ModelSummary(key, model.meta().name(), TYPE_EXPORT)));
        summaries.sort(Comparator.comparing(ModelSummary::key)
                .thenComparing(summary -> TYPE_EXPORT.equals(summary.type()) ? 1 : 0));
        return List.copyOf(summaries);
    }

    /**
     * 反射发现行类型各字段 {@code @ExchangeColumn#optionsProvider} 引用的下拉提供者
     * （按字段声明序、去重），仅返回已注册 bean；引用了未注册提供者时此处静默跳过，由引擎
     * （TemplateGenerator/ImportParser 按列 fail-fast）在真正使用时报"未注册的下拉选项提供者"。
     */
    public List<ColumnSelectProvider> providersOf(Class<?> rowType) {
        return Arrays.stream(rowType.getDeclaredFields())
                .map(field -> field.getAnnotation(ExchangeColumn.class))
                .filter(Objects::nonNull)
                .map(ExchangeColumn::optionsProvider)
                .filter(name -> !name.isEmpty())
                .distinct()
                .map(selectProviders::get)
                .filter(Objects::nonNull)
                .toList();
    }

    /** 按 meta key 建索引；同侧重复 key 抛 IllegalStateException（快失败护住"一 key 一模型"）。 */
    private static <T> Map<String, T> indexBy(String side, List<T> models, Function<T, String> keyOf) {
        Map<String, T> index = new LinkedHashMap<>();
        for (T model : models) {
            String key = keyOf.apply(model);
            if (index.putIfAbsent(key, model) != null) {
                throw new IllegalStateException("重复注册的" + side + "模型 key: " + key);
            }
        }
        return Map.copyOf(index);
    }
}
