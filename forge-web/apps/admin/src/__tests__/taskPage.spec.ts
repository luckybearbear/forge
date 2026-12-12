import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DOMWrapper, mount } from '@vue/test-utils';
import type { VueWrapper } from '@vue/test-utils';
import ElementPlus, { ElMessageBox } from 'element-plus';
import type { MessageBoxData } from 'element-plus';
import type { ExchangeTaskDTO, ExchangeTaskStatus } from '@forge/web-shared';
import { cancelTask, listTasks, taskFileUrl } from '@forge/web-shared';

import TaskPage from '@/views/exchange/task/index.vue';
import { saveDownload } from '@/components/exchange/downloadFile';

vi.mock('@forge/web-shared', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@forge/web-shared')>();
  return {
    ...actual,
    listTasks: vi.fn(),
    cancelTask: vi.fn(),
    taskFileUrl: vi.fn(),
  };
});

// 页内下载走 admin 侧 saveDownload——mock 掉避免真实 blob 请求
vi.mock('@/components/exchange/downloadFile', () => ({ saveDownload: vi.fn() }));

const taskOf = (
  id: string,
  status: ExchangeTaskStatus,
  overrides: Partial<
    Pick<
      ExchangeTaskDTO,
      | 'type'
      | 'modelKey'
      | 'processedRows'
      | 'successRows'
      | 'errorRows'
      | 'sourceFileId'
      | 'errorReportFileId'
      | 'resultFileId'
      | 'errorMessage'
    >
  > = {},
): ExchangeTaskDTO => ({
  id,
  type: 'IMPORT',
  modelKey: 'mold',
  status,
  processedRows: '0',
  successRows: '0',
  errorRows: '0',
  sourceFileId: null,
  errorReportFileId: null,
  resultFileId: null,
  errorMessage: null,
  ...overrides,
});

let wrapper: VueWrapper | undefined;

const mountPage = (): void => {
  wrapper = mount(TaskPage, {
    global: { plugins: [ElementPlus] },
    attachTo: document.body,
  });
};

const rows = (): DOMWrapper<Element>[] =>
  Array.from(document.querySelectorAll('.el-table__row')).map((el) => new DOMWrapper(el));

const rowButton = (row: DOMWrapper<Element>, label: string): DOMWrapper<Element> | undefined =>
  row.findAll('button').find((b) => b.text().includes(label));

const bodyButton = (label: string): DOMWrapper<Element> | undefined => {
  const el = Array.from(document.querySelectorAll('button')).find((b) =>
    b.textContent?.includes(label),
  );
  return el ? new DOMWrapper(el) : undefined;
};

beforeEach(() => {
  vi.useFakeTimers();
  vi.mocked(listTasks).mockReset();
  vi.mocked(cancelTask).mockReset();
  vi.mocked(taskFileUrl).mockReset();
  vi.mocked(saveDownload).mockReset().mockResolvedValue(undefined);
  // 运行时 confirm resolve 的是 'confirm' 串；声明类型 MessageBoxData 是 Action 与输入对象的交集，断言拓宽
  vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as unknown as MessageBoxData);
});

afterEach(() => {
  wrapper?.unmount();
  wrapper = undefined;
  document.body.innerHTML = '';
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('任务中心页（过滤/分页/取消/下载/进行中轮询）', () => {
  it('挂载即拉首页 listTasks({page:0,size:20}) 并渲染行', async () => {
    vi.mocked(listTasks).mockResolvedValue([
      taskOf('t1', 'RUNNING', { modelKey: 'mold', processedRows: '3' }),
      taskOf('t2', 'SUCCESS', { type: 'EXPORT', modelKey: 'mold-export', processedRows: '8' }),
    ]);
    mountPage();

    await vi.waitFor(() => expect(listTasks).toHaveBeenCalledTimes(1));
    expect(listTasks).toHaveBeenCalledWith({ page: 0, size: 20 });
    await vi.waitFor(() => expect(rows()).toHaveLength(2));
    expect(wrapper!.text()).toContain('mold-export'); // 行数据渲染
    expect(wrapper!.text()).toContain('导出'); // 类型列文案（enums 分组）
    expect(wrapper!.text()).toContain('已处理 8 行（成功 0 / 失败 0）'); // 计数 string 契约转数值
  });

  it('type 过滤点击查询 → 以 {type:...} 重拉（applied 态分离：输入不即发）', async () => {
    vi.mocked(listTasks).mockResolvedValue([taskOf('t1', 'SUCCESS')]);
    mountPage();
    await vi.waitFor(() => expect(listTasks).toHaveBeenCalledTimes(1));

    // type 下拉（DOM 首个 select）点选「导入」→ 查询
    const select = document.querySelector<HTMLElement>('.el-select__wrapper');
    await new DOMWrapper(select!).trigger('click');
    await vi.advanceTimersByTimeAsync(0);
    const item = Array.from(document.querySelectorAll('.el-select-dropdown__item')).find((el) =>
      el.textContent?.includes('导入'),
    );
    await new DOMWrapper(item!).trigger('click');
    await vi.advanceTimersByTimeAsync(0);
    expect(listTasks).toHaveBeenCalledTimes(1); // 仅选择不触发请求（查询点击生效）

    await bodyButton('查询')!.trigger('click');
    await vi.waitFor(() => expect(listTasks).toHaveBeenCalledTimes(2));
    expect(listTasks).toHaveBeenLastCalledWith({ type: 'IMPORT', page: 0, size: 20 });
  });

  it('含 RUNNING 行 → 2s 后重拉当前页；全终态 → 停止轮询', async () => {
    vi.mocked(listTasks)
      .mockResolvedValueOnce([taskOf('t1', 'RUNNING')])
      .mockResolvedValue([taskOf('t1', 'SUCCESS')]);
    mountPage();
    await vi.waitFor(() => expect(listTasks).toHaveBeenCalledTimes(1));

    await vi.advanceTimersByTimeAsync(2000);
    expect(listTasks).toHaveBeenCalledTimes(2); // 进行中 → 轮询重拉

    await vi.advanceTimersByTimeAsync(60_000);
    expect(listTasks).toHaveBeenCalledTimes(2); // 已全终态 → 停
  });

  it('进行中行取消：confirm → cancelTask(id) 被调并重拉列表；终态行无取消钮', async () => {
    vi.mocked(listTasks)
      .mockResolvedValueOnce([taskOf('t1', 'RUNNING'), taskOf('t2', 'SUCCESS')])
      .mockResolvedValue([taskOf('t1', 'CANCELED'), taskOf('t2', 'SUCCESS')]);
    mountPage();
    await vi.waitFor(() => expect(listTasks).toHaveBeenCalledTimes(1));
    await vi.waitFor(() => expect(rows()).toHaveLength(2));

    expect(rowButton(rows()[1]!, '取消')).toBeUndefined(); // 终态行不露出必 409 的入口
    await rowButton(rows()[0]!, '取消')!.trigger('click');

    await vi.waitFor(() => expect(cancelTask).toHaveBeenCalledTimes(1));
    expect(cancelTask).toHaveBeenCalledWith('t1');
    expect(ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    await vi.waitFor(() => expect(listTasks).toHaveBeenCalledTimes(2)); // 取消后重拉
  });

  it('终态行按非空 fileId 渲染下载钮 → saveDownload(taskFileUrl(id, fileId))', async () => {
    vi.mocked(listTasks).mockResolvedValue([
      taskOf('t1', 'SUCCESS', {
        sourceFileId: 'src-1',
        resultFileId: 'res-1',
      }),
    ]);
    vi.mocked(taskFileUrl).mockImplementation((_taskId, fileId) => `/files/${fileId}`);
    mountPage();
    await vi.waitFor(() => expect(listTasks).toHaveBeenCalledTimes(1));
    await vi.waitFor(() => expect(rows()).toHaveLength(1));

    const row = rows()[0]!;
    expect(rowButton(row, '源文件')).toBeTruthy();
    expect(rowButton(row, '错误报告')).toBeUndefined(); // fileId 空 → 不渲染
    expect(rowButton(row, '导出文件')).toBeTruthy();

    await rowButton(row, '导出文件')!.trigger('click');
    expect(taskFileUrl).toHaveBeenCalledWith('t1', 'res-1');
    expect(saveDownload).toHaveBeenCalledWith('/files/res-1');
  });
});
