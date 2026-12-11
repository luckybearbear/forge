/**
 * admin 端枚举值集与分组（约定：枚举类一律落 enums）。
 *
 * 契约值集本体（后端枚举名的字符串字面量联合）在 `@forge/web-shared` 的 enums——类型形态、不做运行时
 * 共享；此处放 admin 内需要在运行时判定的分组（成员引用 shared 类型，漂移在编译期显形）。
 */
import type { ExchangeTaskStatus } from '@forge/web-shared';

/**
 * 引入引出任务终态集合：轮询见终态即停（进行中 = PENDING / RUNNING，即全集减本集合）。
 * 与 shared `ExchangeTaskStatus` 的 javadoc 语义一致。
 */
export const TERMINAL_EXCHANGE_TASK_STATUSES: ReadonlySet<ExchangeTaskStatus> =
  new Set<ExchangeTaskStatus>(['SUCCESS', 'PARTIAL_SUCCESS', 'FAILED', 'CANCELED']);
