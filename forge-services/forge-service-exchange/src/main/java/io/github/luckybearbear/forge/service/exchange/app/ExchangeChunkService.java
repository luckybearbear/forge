package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 导入批事务承载（照 demo {@code MaintenanceService#createFromEvent} 的 REQUIRES_NEW 范式）：
 * 每 chunk 一个独立提交（spec §6.4"逐批提交/部分成功"——批内单事务原子，批间独立，一行错误
 * 只影响自身行，不回滚已提交批）。实现只做纯落库委托，事务边界归本类。
 */
@Service
public class ExchangeChunkService {

    /**
     * 承载一批合法行的落库事务：{@code REQUIRES_NEW} 保证与进度/终态迁移事务互不裹挟——
     * chunk 保存失败时已 bump 的进度与后续 finish 不被同一回滚波及。空批为无操作
     * （不开启空事务）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public <T> void saveChunk(ImportModel<T> model, List<T> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        model.saveBatch(rows);
    }
}
