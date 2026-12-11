import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { defineComponent, h } from 'vue';
import { mount } from '@vue/test-utils';
import type { VueWrapper } from '@vue/test-utils';
import type { ExchangeTaskDTO, ExchangeTaskStatus } from '@forge/web-shared';

import { useTaskPolling } from '@/components/exchange/useTaskPolling';
import { TERMINAL_EXCHANGE_TASK_STATUSES } from '@/enums';

const taskOf = (id: string, status: ExchangeTaskStatus, processedRows = '0'): ExchangeTaskDTO => ({
  id,
  type: 'IMPORT',
  modelKey: 'mold',
  status,
  processedRows,
  successRows: processedRows,
  errorRows: '0',
  sourceFileId: null,
  errorReportFileId: null,
  resultFileId: null,
  errorMessage: null,
});

const fetchTask = vi.fn<(id: string) => Promise<ExchangeTaskDTO>>();

let polling: ReturnType<typeof useTaskPolling>;
let wrapper: VueWrapper | undefined;

/** 宿主组件轮询间隔（默认 2000；个别用例在挂载前改写——单组件复用，规避 one-component-per-file 告警）。 */
let intervalMs = 2000;

/** 宿主组件：在 setup 作用域内调用 composable（onScopeDispose 挂到组件作用域——卸载即停）。 */
const Host = defineComponent({
  name: 'PollingHost',
  setup() {
    polling = useTaskPolling(fetchTask, intervalMs);
    return () => h('div');
  },
});

const mountHost = (): void => {
  wrapper = mount(Host);
};

describe('useTaskPolling（任务轮询：定时/终态即停/卸载即停）', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    fetchTask.mockReset();
    intervalMs = 2000;
  });

  afterEach(() => {
    wrapper?.unmount();
    wrapper = undefined;
    vi.useRealTimers();
  });

  it('start 立即拉取一次；此后每 intervalMs（默认 2000）重拉一次，未到点不拉', async () => {
    fetchTask.mockResolvedValue(taskOf('t1', 'RUNNING', '3'));
    mountHost();

    polling.start('t1');
    expect(fetchTask).toHaveBeenCalledTimes(1); // start 同步即发首拉
    expect(fetchTask).toHaveBeenLastCalledWith('t1');

    await vi.advanceTimersByTimeAsync(0);
    expect(polling.task.value?.id).toBe('t1'); // 响应落 task
    expect(polling.task.value?.processedRows).toBe('3'); // 行计数保持字符串形态（Long→String）

    await vi.advanceTimersByTimeAsync(1999);
    expect(fetchTask).toHaveBeenCalledTimes(1); // 未到点不拉
    await vi.advanceTimersByTimeAsync(1);
    expect(fetchTask).toHaveBeenCalledTimes(2); // 2000ms 恰好第二次
    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchTask).toHaveBeenCalledTimes(3);
  });

  it.each(['SUCCESS', 'PARTIAL_SUCCESS', 'FAILED', 'CANCELED'] as const)(
    '状态进入终态 %s 即停：终态后 advance 不再触发',
    async (status) => {
      fetchTask
        .mockResolvedValueOnce(taskOf('t1', 'RUNNING'))
        .mockResolvedValueOnce(taskOf('t1', status, '7'));
      mountHost();

      polling.start('t1');
      await vi.advanceTimersByTimeAsync(2000);
      expect(fetchTask).toHaveBeenCalledTimes(2);
      expect(polling.task.value?.status).toBe(status); // 终态视图仍落 task
      await vi.advanceTimersByTimeAsync(60_000);
      expect(fetchTask).toHaveBeenCalledTimes(2);
    },
  );

  it('首拉即终态：只拉一次，不排定时器', async () => {
    fetchTask.mockResolvedValue(taskOf('t1', 'FAILED'));
    mountHost();

    polling.start('t1');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(fetchTask).toHaveBeenCalledTimes(1);
    expect(polling.task.value?.status).toBe('FAILED');
  });

  it('PENDING 进行中不提前停（与 RUNNING 同属轮询期）', async () => {
    fetchTask.mockResolvedValue(taskOf('t1', 'PENDING'));
    mountHost();

    polling.start('t1');
    await vi.advanceTimersByTimeAsync(4000);
    expect(fetchTask).toHaveBeenCalledTimes(3);
  });

  it('组件卸载后 advance 不再触发（Review Focus 3：轮询泄漏）', async () => {
    fetchTask.mockResolvedValue(taskOf('t1', 'RUNNING'));
    mountHost();

    polling.start('t1');
    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchTask).toHaveBeenCalledTimes(2);

    wrapper?.unmount();
    wrapper = undefined;
    await vi.advanceTimersByTimeAsync(60_000);
    expect(fetchTask).toHaveBeenCalledTimes(2);
  });

  it('卸载时在途请求返回后不重排定时器（弹窗关闭后零后续请求）', async () => {
    let resolveFirst: (task: ExchangeTaskDTO) => void = () => {};
    fetchTask.mockReturnValueOnce(
      new Promise<ExchangeTaskDTO>((resolve) => {
        resolveFirst = resolve;
      }),
    );
    mountHost();

    polling.start('t1');
    expect(fetchTask).toHaveBeenCalledTimes(1);
    wrapper?.unmount();
    wrapper = undefined;

    resolveFirst(taskOf('t1', 'RUNNING'));
    await vi.advanceTimersByTimeAsync(60_000);
    expect(fetchTask).toHaveBeenCalledTimes(1);
  });

  it('stop() 手动停：此后 advance 不触发，可再次 start 复用', async () => {
    fetchTask.mockResolvedValue(taskOf('t1', 'RUNNING'));
    mountHost();

    polling.start('t1');
    polling.stop();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(fetchTask).toHaveBeenCalledTimes(1);

    polling.start('t1');
    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchTask).toHaveBeenCalledTimes(3);
  });

  it('在途未返回时换 id 重启：旧响应丢弃，不覆盖新任务也不误停新轮询', async () => {
    let resolveStale: (task: ExchangeTaskDTO) => void = () => {};
    fetchTask
      .mockReturnValueOnce(
        new Promise<ExchangeTaskDTO>((resolve) => {
          resolveStale = resolve;
        }),
      )
      .mockResolvedValue(taskOf('t2', 'RUNNING'));
    mountHost();

    polling.start('t1');
    polling.start('t2'); // 旧轮询（t1 在途）作废
    expect(polling.task.value).toBeNull(); // 重启清态：不残留上一任务视图
    await vi.advanceTimersByTimeAsync(0);
    expect(polling.task.value?.id).toBe('t2');

    resolveStale(taskOf('t1', 'FAILED')); // 旧响应迟到且是终态
    await vi.advanceTimersByTimeAsync(0);
    expect(polling.task.value?.id).toBe('t2');
    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchTask).toHaveBeenCalledTimes(3);
    expect(fetchTask).toHaveBeenLastCalledWith('t2');
  });

  it('单次拉取失败不中断轮询（失败 toast 归 shared 拦截器）', async () => {
    fetchTask
      .mockRejectedValueOnce(new Error('network'))
      .mockResolvedValue(taskOf('t1', 'RUNNING'));
    mountHost();

    polling.start('t1');
    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchTask).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchTask).toHaveBeenCalledTimes(3);
    expect(polling.task.value?.status).toBe('RUNNING');
  });

  it('自定义 intervalMs：以传入间隔重拉', async () => {
    fetchTask.mockResolvedValue(taskOf('t1', 'RUNNING'));
    intervalMs = 500;
    mountHost();

    polling.start('t1');
    await vi.advanceTimersByTimeAsync(500);
    expect(fetchTask).toHaveBeenCalledTimes(2);
  });

  it('终态集合钉子：恰为四终态（PENDING/RUNNING 不在内）', () => {
    expect([...TERMINAL_EXCHANGE_TASK_STATUSES].sort()).toEqual([
      'CANCELED',
      'FAILED',
      'PARTIAL_SUCCESS',
      'SUCCESS',
    ]);
  });
});
