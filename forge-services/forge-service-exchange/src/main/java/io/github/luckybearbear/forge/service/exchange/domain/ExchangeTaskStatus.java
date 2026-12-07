package io.github.luckybearbear.forge.service.exchange.domain;

/**
 * 任务状态机（spec §5.3）：PENDING→RUNNING→SUCCESS/PARTIAL_SUCCESS/FAILED；PENDING/RUNNING→CANCELED
 * （用户主动取消）。终态单向不可逆，迁移（markRunning/bump/finish/cancel）由仓储 @Modifying
 * 查询承担（Task 13 定签名），实体只承载数据不承载状态迁移业务方法。
 */
public enum ExchangeTaskStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    PARTIAL_SUCCESS,
    FAILED,
    CANCELED
}
