package io.github.luckybearbear.forge.contract.exchange;

import java.time.Instant;

/**
 * 引入引出任务完成事件（type 区分 import/export）：service-exchange 在任务终态
 * （completed/failed/partial）时发布，消费方据此刷新任务视图与通知。
 *
 * <p>契约事件 payload 必带 {@code tenantId} 铁律——异步监听线程不继承 TTL 租户上下文，
 * 发布方显式携带当前租户（同 MoldRepairRequested 约定，spec §6.1）。
 */
public record ExchangeTaskCompleted(String tenantId, String taskId, String type, String modelKey, String status,
        long successRows, long errorRows, Instant occurredAt) {}
