package io.github.luckybearbear.forge.service.exchange.controller.app;

import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;

/**
 * 引入引出任务视图（spec §7.1 任务详情/列表/建任务响应）：type/status 取枚举名（前端契约字符串），
 * 计数三列为终值快照；三个文件 id（源/结果/错误报告）供下载端点寻址。
 */
public record ExchangeTaskView(
        String id,
        String type,
        String modelKey,
        String status,
        long processedRows,
        long successRows,
        long errorRows,
        String sourceFileId,
        String errorReportFileId,
        String resultFileId,
        String errorMessage) {

    public static ExchangeTaskView from(ExchangeTaskEntity task) {
        return new ExchangeTaskView(
                task.getId(),
                task.getType().name(),
                task.getModelKey(),
                task.getStatus().name(),
                task.getProcessedRows(),
                task.getSuccessRows(),
                task.getErrorRows(),
                task.getSourceFileId(),
                task.getErrorReportFileId(),
                task.getResultFileId(),
                task.getErrorMessage());
    }
}
