/**
 * 单任务轮询 composable（spec §2"轮询"：仅进行中每 2s 拉 `GET /tasks/{id}`，终态即停，卸载即停）。
 *
 * 节奏：`start` 同步发首拉，此后每次**响应落地后**隔 intervalMs 再拉（串行——上一发未返回不叠发，
 * 慢请求下不会堆积在途请求）。终态（{@link TERMINAL_EXCHANGE_TASK_STATUSES}）即停；拉取失败不中断
 * 轮询（失败 toast 归 shared 拦截器，瞬时故障后自愈）。
 *
 * 现状提示：admin 面 `/admin-api/exchange/**` 端点随"租户身份进管理台"裁定裁缓 v2，尚不存在——
 * 本 composable 是组件资产（单测 mock API 层），不应挂到菜单/路由上。
 */
import { getCurrentScope, onScopeDispose, ref } from 'vue';
import type { Ref } from 'vue';
import type { ExchangeTaskDTO, ExchangeTaskStatus } from '@forge/web-shared';

import { TERMINAL_EXCHANGE_TASK_STATUSES } from '@/enums';

/** 任务是否已进入终态（SUCCESS/PARTIAL_SUCCESS/FAILED/CANCELED）。 */
export function isTerminalTaskStatus(status: ExchangeTaskStatus): boolean {
  return TERMINAL_EXCHANGE_TASK_STATUSES.has(status);
}

export interface TaskPolling {
  /** 当前任务视图；`start` 时清空，首拉响应后落值（终态视图保留）。 */
  task: Ref<ExchangeTaskDTO | null>;
  /** 立即拉取一次，此后每 intervalMs 重拉；重复调用先作废上一轮（在途响应丢弃）。 */
  start(id: string): void;
  /** 停止轮询（卸载时自动调用；`task` 保留停时视图）。 */
  stop(): void;
}

export function useTaskPolling(
  fetchTask: (id: string) => Promise<ExchangeTaskDTO>,
  intervalMs = 2000,
): TaskPolling {
  const task = ref<ExchangeTaskDTO | null>(null);

  let timer: ReturnType<typeof setTimeout> | undefined;
  /** 轮次代号：每次 stop/start 递增——在途响应凭它判别是否已过期。 */
  let round = 0;

  function stop(): void {
    round += 1;
    if (timer !== undefined) {
      clearTimeout(timer);
      timer = undefined;
    }
  }

  function schedule(expectedRound: number, id: string): void {
    timer = setTimeout(() => {
      timer = undefined;
      void pull(expectedRound, id);
    }, intervalMs);
  }

  async function pull(expectedRound: number, id: string): Promise<void> {
    let fetched: ExchangeTaskDTO;
    try {
      fetched = await fetchTask(id);
    } catch {
      // 失败 toast 已由拦截器统一弹——不作终态，下一轮照常重拉
      if (expectedRound === round) schedule(expectedRound, id);
      return;
    }
    if (expectedRound !== round) return; // 轮次已作废（stop 或重启）：丢弃迟到响应
    task.value = fetched;
    if (isTerminalTaskStatus(fetched.status)) {
      stop();
      return;
    }
    schedule(expectedRound, id);
  }

  function start(id: string): void {
    stop();
    task.value = null;
    void pull(round, id);
  }

  // 组件卸载 / effectScope 停止 → 自动停轮询（Review Focus 3：轮询泄漏）
  if (getCurrentScope()) onScopeDispose(stop);

  return { task, start, stop };
}
