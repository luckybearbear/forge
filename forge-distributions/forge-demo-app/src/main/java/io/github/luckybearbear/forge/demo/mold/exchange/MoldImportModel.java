package io.github.luckybearbear.forge.demo.mold.exchange;

import io.github.luckybearbear.forge.contract.mold.MoldStatus;
import io.github.luckybearbear.forge.demo.mold.domain.MoldJpaEntity;
import io.github.luckybearbear.forge.demo.mold.domain.MoldRepository;
import io.github.luckybearbear.forge.platform.excel.ColumnOption;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 模具导入模型（Task 16 首接入，spec §5.3）：demo 侧 bean——demo 组件扫描拾取后由
 * service-exchange 的注册表按 meta key="mold" 索引（导入/导出为两个独立命名空间，双侧同 key 合法）。
 *
 * <p><b>UPSERT 自决合并（T14 定案协议）</b>：执行器每合法 chunk 调一次
 * {@link #loadExisting}（返回值执行器不解释），存量合并判断完全归属 {@link #saveBatch}——
 * 其内部按<b>本批键集</b>重查 {@code findByMoldNumberIn} 自决插入/更新，强一致且不依赖
 * loadExisting 的调用时序（saveBatch 在 REQUIRES_NEW 批事务内被调，重查与落库同事务，
 * 合并判断与写入之间无窗口）。批内同业务键去重（后者胜）——否则同批两行同键将违反
 * (tenant_id, mold_number) 唯一索引使整批回滚。
 *
 * <p>status 转换：行字段经引擎 options 列回写后为<b>值形态</b>（= 枚举名）；此处经
 * {@link MoldStatusProvider} 选项反查兼容标签/值两种形态，未匹配为编程错误快失败
 * （非法标签在解析侧行校验已拦，到不了 saveBatch）。
 */
@Component
public class MoldImportModel implements ImportModel<MoldRow> {

    private final MoldRepository repository;
    private final Map<String, MoldStatus> statusByLabelOrValue;

    public MoldImportModel(MoldRepository repository, MoldStatusProvider statusProvider) {
        this.repository = repository;
        Map<String, MoldStatus> index = new HashMap<>();
        for (ColumnOption option : statusProvider.getOptions()) {
            MoldStatus status = MoldStatus.valueOf(option.value());
            index.put(option.value(), status);
            index.put(option.label(), status);
        }
        this.statusByLabelOrValue = Map.copyOf(index);
    }

    @Override
    public ExchangeSheetMeta meta() {
        return new ExchangeSheetMeta("mold", "模具", MoldRow.class, WriteMode.UPSERT,
                "moldNumber", "mold:import");
    }

    @Override
    public Map<String, MoldRow> loadExisting(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return Map.of();
        }
        return repository.findByMoldNumberIn(keys).stream()
                .collect(Collectors.toMap(MoldJpaEntity::getMoldNumber, MoldImportModel::toRow));
    }

    @Override
    public void saveBatch(List<MoldRow> rows) {
        // 批内同键去重（后者胜，LinkedHashMap 保首见次序——saveAll 顺序稳定便于断言/追踪）
        Map<String, MoldRow> rowsByNumber = new LinkedHashMap<>();
        for (MoldRow row : rows) {
            rowsByNumber.put(row.getMoldNumber(), row);
        }
        Map<String, MoldJpaEntity> existing = repository.findByMoldNumberIn(rowsByNumber.keySet()).stream()
                .collect(Collectors.toMap(MoldJpaEntity::getMoldNumber, Function.identity()));
        List<MoldJpaEntity> batch = new ArrayList<>(rowsByNumber.size());
        rowsByNumber.forEach((moldNumber, row) -> {
            MoldJpaEntity entity = existing.get(moldNumber);
            if (entity == null) {
                batch.add(new MoldJpaEntity(moldNumber, row.getName(), row.getSpecification(),
                        statusOf(row.getStatus())));
            } else {
                // 原实例原地更新（托管态 + 乐观锁增量更新，id/审计字段保留）
                entity.setName(row.getName());
                entity.setSpecification(row.getSpecification());
                entity.setStatus(statusOf(row.getStatus()));
                batch.add(entity);
            }
        });
        repository.saveAll(batch);
    }

    private MoldStatus statusOf(String status) {
        MoldStatus resolved = statusByLabelOrValue.get(status);
        if (resolved == null) {
            throw new IllegalStateException("未知模具状态: " + status);
        }
        return resolved;
    }

    private static MoldRow toRow(MoldJpaEntity entity) {
        return new MoldRow(entity.getMoldNumber(), entity.getName(), entity.getSpecification(),
                entity.getStatus().name());
    }
}
