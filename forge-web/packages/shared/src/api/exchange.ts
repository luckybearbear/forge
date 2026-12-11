/**
 * 引入引出域（/exchange/*——后端 ExchangeAppController 的 8 端点，双端前缀自动前插 /admin-api）。
 *
 * 现状提示：admin 面（/admin-api/exchange/**）端点随"租户身份进管理台"裁定裁缓 v2，尚不存在——
 * 本文件是后续组件资产的唯一消费面（单测 mock API 层），不应挂到菜单/路由上。
 *
 * 契约：任务视图行计数三字段为字符串（Long→String 全局序列化，见 ExchangeTaskDTO）；
 * 任务分页响应是裸数组（无 total）；模板/文件下载只拼 URL，下载走 `download()`（blob 分支）。
 */
import type { CreateExportRequest, ExchangeModelSummary, ExchangeTaskDTO } from '../types';
import { get, post, put, upload } from '../index';

/** 当前租户可用模型列表（key 升序；同一 key 的导入侧/导出侧各一行）。 */
export function listModels(): Promise<ExchangeModelSummary[]> {
  return get('/exchange/models');
}

/**
 * 创建导入任务：multipart 含 `file` 与 `modelKey` 两键——上传成功即返回任务视图（PENDING）。
 * 非白名单文件（扩展名/magic number）后端回 EXCH-0415（HTTP 415）。
 */
export function createImport(file: File, modelKey: string): Promise<ExchangeTaskDTO> {
  const data = new FormData();
  data.append('file', file);
  data.append('modelKey', modelKey);
  return upload('/exchange/imports', data);
}

/** 创建导出任务（无源文件；modelKey 未注册后端回 EXCH-0400）。 */
export function createExport(modelKey: string): Promise<ExchangeTaskDTO> {
  const request: CreateExportRequest = { modelKey };
  return post('/exchange/exports', request);
}

/**
 * 任务分页（裸数组，无 total）：type/status 可选过滤（枚举名精确匹配，非法值后端回 400）；
 * page 从 0 起。
 */
export function listTasks(params: {
  type?: string;
  status?: string;
  page: number;
  size: number;
}): Promise<ExchangeTaskDTO[]> {
  return get('/exchange/tasks', params);
}

/** 任务详情：不存在/跨租户 → EXCH-0404（404）。 */
export function getTask(id: string): Promise<ExchangeTaskDTO> {
  return get(`/exchange/tasks/${encodeURIComponent(id)}`);
}

/**
 * 协作式取消（无 body）：PENDING/RUNNING→CANCELED 静默成功；已终态 409（EXCH-0409，拦截器已 toast）。
 */
export function cancelTask(id: string): Promise<void> {
  return put(`/exchange/tasks/${encodeURIComponent(id)}/cancel`);
}

/** 模板下载 URL（导入侧优先解析，仅导出侧注册的模型亦可取）——只拼不发，下载走 `download()`。 */
export function templateUrl(modelKey: string): string {
  return `/exchange/models/${encodeURIComponent(modelKey)}/template`;
}

/**
 * 任务文件下载 URL（源文件/错误报告/导出产物——fileId 取任务视图三个文件 id 之一，否则 404）
 * ——只拼不发，下载走 `download()`。
 */
export function taskFileUrl(taskId: string, fileId: string): string {
  return `/exchange/tasks/${encodeURIComponent(taskId)}/files/${encodeURIComponent(fileId)}`;
}
