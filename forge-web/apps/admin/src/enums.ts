/**
 * admin 端枚举值集与分组（约定：枚举类一律落 enums）。
 *
 * 契约值集本体（后端枚举名的字符串字面量联合）在 `@forge/web-shared` 的 enums——类型形态、不做运行时
 * 共享；此处放 admin 内需要在运行时判定的分组（成员引用 shared 类型，漂移在编译期显形）。
 */
import type { ExchangeTaskStatus, ExchangeTaskType } from '@forge/web-shared';

/**
 * 引入引出任务终态集合：轮询见终态即停（进行中 = PENDING / RUNNING，即全集减本集合）。
 * 与 shared `ExchangeTaskStatus` 的 javadoc 语义一致。
 */
export const TERMINAL_EXCHANGE_TASK_STATUSES: ReadonlySet<ExchangeTaskStatus> =
  new Set<ExchangeTaskStatus>(['SUCCESS', 'PARTIAL_SUCCESS', 'FAILED', 'CANCELED']);

/** Element Plus tag 的 type 字面量子集（本域状态 tag 用到的四色）。 */
export type ExchangeTaskTagType = 'success' | 'danger' | 'info' | 'warning';

/**
 * 引入引出任务状态 → 状态 tag 颜色分组（TaskProgressDialog 状态 tag）：
 * 进行中 warning；SUCCESS/PARTIAL_SUCCESS success；FAILED danger；CANCELED info。
 */
export const EXCHANGE_TASK_STATUS_TAG_TYPES: Record<ExchangeTaskStatus, ExchangeTaskTagType> = {
  PENDING: 'warning',
  RUNNING: 'warning',
  SUCCESS: 'success',
  PARTIAL_SUCCESS: 'success',
  FAILED: 'danger',
  CANCELED: 'info',
};

/** 引入引出任务状态 → 中文文案（状态 tag 显示文本；任务中心页状态过滤下拉复用同组）。 */
export const EXCHANGE_TASK_STATUS_LABELS: Record<ExchangeTaskStatus, string> = {
  PENDING: '排队中',
  RUNNING: '进行中',
  SUCCESS: '成功',
  PARTIAL_SUCCESS: '部分成功',
  FAILED: '失败',
  CANCELED: '已取消',
};

/** 引入引出任务方向 → 中文文案（任务中心页类型列显示与类型过滤下拉）。 */
export const EXCHANGE_TASK_TYPE_LABELS: Record<ExchangeTaskType, string> = {
  IMPORT: '导入',
  EXPORT: '导出',
};
