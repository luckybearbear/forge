import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DOMWrapper, mount } from '@vue/test-utils';
import type { VueWrapper } from '@vue/test-utils';
import { nextTick } from 'vue';
import { createPinia } from 'pinia';
import ElementPlus from 'element-plus';
import type { UploadFile } from 'element-plus';
import type { ExchangeModelSummary, ExchangeTaskDTO, ExchangeTaskStatus } from '@forge/web-shared';
import {
  createExport,
  createImport,
  getTask,
  listModels,
  taskFileUrl,
  templateUrl,
} from '@forge/web-shared';

import ImportExportActions from '@/components/exchange/ImportExportActions.vue';
import ImportDialog from '@/components/exchange/ImportDialog.vue';
import TaskProgressDialog from '@/components/exchange/TaskProgressDialog.vue';
import { saveDownload } from '@/components/exchange/downloadFile';
import { checkPermission } from '@/store/permission';

vi.mock('@forge/web-shared', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@forge/web-shared')>();
  return {
    ...actual,
    listModels: vi.fn(),
    createImport: vi.fn(),
    createExport: vi.fn(),
    getTask: vi.fn(),
    templateUrl: vi.fn(),
    taskFileUrl: vi.fn(),
  };
});

// 权限判定单点 mock（Global Constraints：checkPermission 是任一命中语义，组件内双码与靠两次调用实现）
vi.mock('@/store/permission', () => ({ checkPermission: vi.fn() }));

// 下载走 admin 侧 saveDownload——mock 掉避免真实 blob 请求
vi.mock('@/components/exchange/downloadFile', () => ({ saveDownload: vi.fn() }));

const taskOf = (
  id: string,
  status: ExchangeTaskStatus,
  overrides: Partial<
    Pick<
      ExchangeTaskDTO,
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

const mountGlobal = () => ({ plugins: [ElementPlus, createPinia()] });

const bodyText = (): string => document.body.textContent ?? '';

const bodyButton = (label: string): DOMWrapper<Element> | undefined => {
  const el = Array.from(document.querySelectorAll('button')).find((b) =>
    b.textContent?.includes(label),
  );
  return el ? new DOMWrapper(el) : undefined;
};

afterEach(() => {
  wrapper?.unmount();
  wrapper = undefined;
  document.body.innerHTML = '';
});

describe('ImportExportActions（按钮组：逐按钮双码与 + 三动作）', () => {
  const ALL = [
    'exchange:task:view',
    'exchange:import',
    'exchange:export',
    'mold:import',
    'mold:export',
  ];

  beforeEach(() => {
    vi.mocked(checkPermission).mockReset();
    vi.mocked(templateUrl).mockReset();
    vi.mocked(createExport).mockReset();
    vi.mocked(getTask).mockReset();
    vi.mocked(saveDownload).mockReset().mockResolvedValue(undefined);
  });

  function mountActions(granted: string[]): void {
    vi.mocked(checkPermission).mockImplementation((_authorities, required) =>
      granted.includes(required as string),
    );
    wrapper = mount(ImportExportActions, {
      props: { modelKey: 'mold', importAuthority: 'mold:import', exportAuthority: 'mold:export' },
      global: mountGlobal(),
    });
  }

  const buttonLabels = (): string[] => wrapper!.findAll('button').map((b) => b.text().trim());

  const clickButton = async (label: string): Promise<void> => {
    const button = wrapper!.findAll('button').find((b) => b.text().includes(label));
    await button!.trigger('click');
  };

  it('双码齐 → 三按钮全在（Review Focus 1 基准象限）', () => {
    mountActions(ALL);
    expect(buttonLabels()).toEqual(['下载模板', '导入', '导出']);
  });

  it('缺模型导入码 mold:import → 模板钮与导入钮不在，仅导出钮在', () => {
    mountActions(ALL.filter((code) => code !== 'mold:import'));
    expect(buttonLabels()).toEqual(['导出']);
  });

  it('缺模型导出码 mold:export → 仅导出钮不在', () => {
    mountActions(ALL.filter((code) => code !== 'mold:export'));
    expect(buttonLabels()).toEqual(['下载模板', '导入']);
  });

  it('缺平台码 exchange:task:view → 仅模板钮不在', () => {
    mountActions(ALL.filter((code) => code !== 'exchange:task:view'));
    expect(buttonLabels()).toEqual(['导入', '导出']);
  });

  it('缺平台码 exchange:import → 仅导入钮不在', () => {
    mountActions(ALL.filter((code) => code !== 'exchange:import'));
    expect(buttonLabels()).toEqual(['下载模板', '导出']);
  });

  it('缺平台码 exchange:export → 仅导出钮不在', () => {
    mountActions(ALL.filter((code) => code !== 'exchange:export'));
    expect(buttonLabels()).toEqual(['下载模板', '导入']);
  });

  it('模板钮点击 → saveDownload(templateUrl(modelKey))', async () => {
    mountActions(ALL);
    vi.mocked(templateUrl).mockReturnValue('/exchange/models/mold/template');
    await clickButton('下载模板');
    expect(templateUrl).toHaveBeenCalledWith('mold');
    expect(saveDownload).toHaveBeenCalledWith('/exchange/models/mold/template');
  });

  it('导出钮点击 → createExport(modelKey) 被调、emit imported(task) 且自动开进度弹窗起轮询', async () => {
    mountActions(ALL);
    const task = taskOf('t-export', 'PENDING');
    vi.mocked(createExport).mockResolvedValue(task);
    vi.mocked(getTask).mockResolvedValue(task);
    await clickButton('导出');
    await vi.waitFor(() => expect(wrapper!.emitted('imported')).toBeTruthy());
    expect(createExport).toHaveBeenCalledWith('mold');
    expect(wrapper!.emitted('imported')![0]).toEqual([task]);

    const progress = wrapper!.findComponent(TaskProgressDialog);
    expect(progress.exists()).toBe(true); // 导出路径同 spec §3 流向：直接建任务 → TaskProgressDialog
    expect(progress.props('initial')).toEqual(task);
    expect(getTask).toHaveBeenCalledWith('t-export'); // 进度弹窗打开即起轮询
  });

  it('导入钮点击 → 开 ImportDialog；created → 关导入弹窗、开进度弹窗并 emit imported', async () => {
    mountActions(ALL);
    await clickButton('导入');

    const dialog = wrapper!.findComponent(ImportDialog);
    expect(dialog.exists()).toBe(true);
    expect(dialog.props('modelValue')).toBe(true);
    expect(dialog.props('modelKey')).toBe('mold');

    const task = taskOf('t-import', 'PENDING');
    vi.mocked(getTask).mockResolvedValue(task);
    (dialog.vm.$emit as (event: string, ...args: unknown[]) => void)('created', task);
    await nextTick();

    expect(dialog.props('modelValue')).toBe(false);
    expect(wrapper!.emitted('imported')?.[0]).toEqual([task]);
    const progress = wrapper!.findComponent(TaskProgressDialog);
    expect(progress.exists()).toBe(true);
    expect(progress.props('initial')).toEqual(task);
    expect(getTask).toHaveBeenCalledWith('t-import'); // 进度弹窗打开即起轮询
  });
});

describe('ImportDialog（手动上传 + 确认建任务）', () => {
  const models: ExchangeModelSummary[] = [
    { key: 'mold', name: '模具', type: 'IMPORT' },
    { key: 'mold-export', name: '模具导出', type: 'EXPORT' },
  ];

  beforeEach(() => {
    vi.mocked(listModels).mockReset();
    vi.mocked(createImport).mockReset();
  });

  function mountDialog(props: Record<string, unknown> = {}): void {
    wrapper = mount(ImportDialog, {
      props: { modelValue: true, ...props },
      global: mountGlobal(),
      attachTo: document.body,
    });
  }

  // 弹窗 append-to-body：select 与下拉项都 teleport 到 document.body，经 document 直查
  const selectWrapper = (): DOMWrapper<Element> => {
    const el =
      document.querySelector<HTMLElement>('.el-select__wrapper') ??
      document.querySelector<HTMLElement>('.el-select');
    return new DOMWrapper(el!);
  };

  const openDropdown = async (): Promise<void> => {
    await selectWrapper()!.trigger('click');
    await nextTick();
    await nextTick();
  };

  const dropdownItems = (): string[] =>
    Array.from(document.querySelectorAll('.el-select-dropdown__item')).map((el) =>
      (el.textContent ?? '').trim(),
    );

  const clickDropdownItem = async (label: string): Promise<void> => {
    const el = Array.from(document.querySelectorAll('.el-select-dropdown__item')).find((item) =>
      item.textContent?.includes(label),
    );
    await new DOMWrapper(el!).trigger('click');
    await nextTick();
  };

  const attachFile = async (name = 'data.xlsx'): Promise<File> => {
    const raw = new File(['1,mold'], name);
    const onChange = wrapper!.findComponent({ name: 'ElUpload' }).props('onChange') as (
      file: UploadFile,
    ) => void;
    onChange({ name, raw } as unknown as UploadFile);
    await nextTick();
    return raw;
  };

  const confirmButton = (): DOMWrapper<Element> => bodyButton('开始导入')!;

  it('modelKey 缺省：打开即拉 listModels，下拉只保留 IMPORT 侧模型', async () => {
    vi.mocked(listModels).mockResolvedValue(models);
    mountDialog();
    await vi.waitFor(() => expect(listModels).toHaveBeenCalledTimes(1));
    await openDropdown();
    expect(dropdownItems()).toEqual(['模具']);
  });

  it('选模型 + 挂文件 + 确认 → createImport(file, modelKey) 被调 → emit created 并自动关闭', async () => {
    vi.mocked(listModels).mockResolvedValue(models);
    const task = taskOf('t-import', 'PENDING');
    vi.mocked(createImport).mockResolvedValue(task);
    mountDialog();
    await vi.waitFor(() => expect(listModels).toHaveBeenCalledTimes(1));

    await openDropdown();
    await clickDropdownItem('模具');
    const raw = await attachFile();
    await confirmButton().trigger('click');

    await vi.waitFor(() => expect(createImport).toHaveBeenCalledTimes(1));
    expect(createImport).toHaveBeenCalledWith(raw, 'mold');
    await vi.waitFor(() => expect(wrapper!.emitted('created')).toBeTruthy());
    expect(wrapper!.emitted('created')![0]).toEqual([task]);
    expect(wrapper!.emitted('update:modelValue')?.at(-1)).toEqual([false]); // 成功后自动关闭
  });

  it('选模型但未挂文件确认 → createImport 不被调', async () => {
    vi.mocked(listModels).mockResolvedValue(models);
    mountDialog();
    await vi.waitFor(() => expect(listModels).toHaveBeenCalledTimes(1));

    await openDropdown();
    await clickDropdownItem('模具');
    await confirmButton().trigger('click');
    await nextTick();
    expect(createImport).not.toHaveBeenCalled();
  });

  it('modelKey 已提供：不拉模型列表、无下拉，确认直达 createImport(file, modelKey)', async () => {
    const task = taskOf('t-import2', 'PENDING');
    vi.mocked(createImport).mockResolvedValue(task);
    mountDialog({ modelKey: 'mold' });
    await nextTick();
    expect(listModels).not.toHaveBeenCalled();
    expect(document.querySelector('.el-select__wrapper')).toBeNull();

    const raw = await attachFile();
    await confirmButton().trigger('click');
    await vi.waitFor(() => expect(createImport).toHaveBeenCalledTimes(1));
    expect(createImport).toHaveBeenCalledWith(raw, 'mold');
  });
});

describe('TaskProgressDialog（进度轮询 + 计数 + 终态下载钮）', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.mocked(getTask).mockReset();
    vi.mocked(taskFileUrl).mockReset();
    vi.mocked(saveDownload).mockReset().mockResolvedValue(undefined);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  function mountProgress(initial: ExchangeTaskDTO): void {
    wrapper = mount(TaskProgressDialog, {
      props: { initial, modelValue: true },
      global: mountGlobal(),
      attachTo: document.body,
    });
  }

  it('打开即起轮询：初始快照先渲染，advance 后按轮询结果更新计数', async () => {
    vi.mocked(getTask)
      .mockResolvedValueOnce(
        taskOf('t1', 'RUNNING', { processedRows: '3', successRows: '2', errorRows: '1' }),
      )
      .mockResolvedValue(taskOf('t1', 'SUCCESS', { processedRows: '8', successRows: '8' }));
    mountProgress(taskOf('t1', 'RUNNING', { processedRows: '1' }));

    expect(getTask).toHaveBeenCalledTimes(1); // 打开（挂载）即 start 首拉
    expect(getTask).toHaveBeenCalledWith('t1');
    await vi.advanceTimersByTimeAsync(0);
    expect(bodyText()).toContain('已处理 3 行（成功 2 / 失败 1）');

    await vi.advanceTimersByTimeAsync(2000);
    expect(getTask).toHaveBeenCalledTimes(2);
    expect(bodyText()).toContain('已处理 8 行（成功 8 / 失败 0）');
  });

  it('终态 SUCCESS：按非空 fileId 渲染三个下载钮，点击 saveDownload(taskFileUrl(id, fileId))；终态后不再拉取', async () => {
    vi.mocked(getTask).mockResolvedValue(
      taskOf('t1', 'SUCCESS', {
        sourceFileId: 'src-1',
        errorReportFileId: 'err-1',
        resultFileId: 'res-1',
      }),
    );
    vi.mocked(taskFileUrl).mockImplementation((_taskId, fileId) => `/files/${fileId}`);
    mountProgress(taskOf('t1', 'PENDING'));
    await vi.advanceTimersByTimeAsync(0);

    expect(getTask).toHaveBeenCalledTimes(1);
    expect(bodyButton('源文件')).toBeTruthy();
    expect(bodyButton('错误报告')).toBeTruthy();
    expect(bodyButton('导出文件')).toBeTruthy();

    await bodyButton('导出文件')!.trigger('click');
    expect(taskFileUrl).toHaveBeenCalledWith('t1', 'res-1');
    expect(saveDownload).toHaveBeenCalledWith('/files/res-1');

    await vi.advanceTimersByTimeAsync(60_000);
    expect(getTask).toHaveBeenCalledTimes(1); // 终态即停
  });

  it('FAILED：渲染 errorMessage；fileId 全空（错误报告 null 形态）→ 无下载钮', async () => {
    vi.mocked(getTask).mockResolvedValue(
      taskOf('t1', 'FAILED', { errorMessage: '第 5 行日期格式非法' }),
    );
    mountProgress(taskOf('t1', 'RUNNING'));
    await vi.advanceTimersByTimeAsync(0);

    expect(bodyText()).toContain('第 5 行日期格式非法');
    expect(bodyButton('源文件')).toBeUndefined();
    expect(bodyButton('错误报告')).toBeUndefined();
    expect(bodyButton('导出文件')).toBeUndefined();
  });

  it('关闭弹窗 → 轮询即停，此后 advance 不再拉取（Review Focus 3）', async () => {
    vi.mocked(getTask).mockResolvedValue(taskOf('t1', 'RUNNING'));
    mountProgress(taskOf('t1', 'RUNNING'));
    await vi.advanceTimersByTimeAsync(2000);
    expect(getTask).toHaveBeenCalledTimes(2);

    await wrapper!.setProps({ modelValue: false });
    await vi.advanceTimersByTimeAsync(60_000);
    expect(getTask).toHaveBeenCalledTimes(2);
  });
});
