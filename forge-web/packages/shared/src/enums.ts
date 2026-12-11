/**
 * 枚举值集（与后端契约枚举同名同值的字符串字面量联合——值是契约级稳定串，不做运行时共享）。
 * 后端以枚举 name 入 JSON（type/status 等），前端以联合类型收口；逐域成组落位于此。
 */

/** 引入引出方向（后端 ExchangeTaskType 枚举名）。 */
export type ExchangeTaskType = 'IMPORT' | 'EXPORT';

/**
 * 引入引出任务状态（后端 ExchangeTaskStatus 枚举名）。
 * PENDING/RUNNING 为进行中（轮询期）；后四个为终态（轮询见终态即停）。
 */
export type ExchangeTaskStatus =
  'PENDING' | 'RUNNING' | 'SUCCESS' | 'PARTIAL_SUCCESS' | 'FAILED' | 'CANCELED';
