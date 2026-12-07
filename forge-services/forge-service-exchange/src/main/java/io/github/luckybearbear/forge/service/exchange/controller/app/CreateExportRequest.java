package io.github.luckybearbear.forge.service.exchange.controller.app;

import jakarta.validation.constraints.NotBlank;

/**
 * 创建导出任务请求体（spec §7.1 POST /exchange/exports）：modelKey 必填（未注册 key 由服务层
 * registry 解析拒以 EXCH-0400）；接入方自定义 filter 透传为 v2 演进项（spec §7.1 备注）。
 */
public record CreateExportRequest(@NotBlank String modelKey) {
}
