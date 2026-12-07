package io.github.luckybearbear.forge.demo.mold.exchange;

import io.github.luckybearbear.forge.demo.mold.domain.MoldJpaEntity;
import io.github.luckybearbear.forge.demo.mold.domain.MoldRepository;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * 模具导出模型（Task 16 首接入）：fetchPage 走 {@link MoldRepository#pageBy} 稳定定序分页映射
 * （offset/limit → 页号/页大小），status 存值形态（枚举名）——值→标签由写出器按 moldStatus
 * 提供者反转换；count 覆盖为仓储计数（判别式租户过滤同源），导出进度按总数推进。
 */
@Component
public class MoldExportModel implements ExportModel<MoldRow> {

    private final MoldRepository repository;

    public MoldExportModel(MoldRepository repository) {
        this.repository = repository;
    }

    @Override
    public ExchangeSheetMeta meta() {
        return new ExchangeSheetMeta("mold", "模具", MoldRow.class, WriteMode.UPSERT,
                "moldNumber", "mold:export");
    }

    @Override
    public List<MoldRow> fetchPage(long offset, int limit) {
        // 执行器自 0 起以 limit 为步进驱动（offset 恒为 limit 整数倍），页号 = offset / limit
        return repository.pageBy(PageRequest.of((int) (offset / limit), limit))
                .map(MoldExportModel::toRow)
                .getContent();
    }

    @Override
    public long count() {
        return repository.count();
    }

    private static MoldRow toRow(MoldJpaEntity entity) {
        return new MoldRow(entity.getMoldNumber(), entity.getName(), entity.getSpecification(),
                entity.getStatus().name());
    }
}
