package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;

/**
 * 引入引出任务执行器入口（spec §6.4）：建任务方（T15 控制器）在事务提交后调用 {@link #submit}
 * 异步驱动任务管线；执行逻辑收在本接口之后，将来如需调度触发只换实现。
 *
 * <p>实现约定：submit 必须<b>非阻塞</b>（Web 线程不被长任务占用）；满载拒绝时任务行保持
 * PENDING（下轮提交/启动恢复兜底），由实现自行记日志。
 */
public interface TaskExecutor {

    /** 提交异步执行（任务行自带 tenantId/type/id，worker 线程据此恢复上下文与分发）。 */
    void submit(ExchangeTaskEntity task);
}
