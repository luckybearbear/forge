import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DOMWrapper, mount } from '@vue/test-utils';
import type { VueWrapper } from '@vue/test-utils';
import ElementPlus from 'element-plus';
import { defineComponent } from 'vue';
import type { MoldView } from '@forge/web-shared';
import { listMolds } from '@forge/web-shared';

import MoldPage from '@/views/demo/mold/index.vue';

vi.mock('@forge/web-shared', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@forge/web-shared')>();
  return {
    ...actual,
    listMolds: vi.fn(),
  };
});

/**
 * ImportExportActions 桩：本 spec 的断言面是「页面 → 组件的 props 接线」（冻结断言③），
 * 组件自身行为（双码可见性/弹窗承接）归 exchangeComponents.spec——桩隔离避免 store 装配耦合。
 */
const ImportExportActionsStub = defineComponent({
  name: 'ImportExportActions',
  props: {
    modelKey: { type: String, required: true },
    importAuthority: { type: String, required: true },
    exportAuthority: { type: String, required: true },
  },
  template: '<div class="iea-stub" />',
});

const moldOf = (
  id: string,
  moldNumber: string,
  overrides: Partial<Pick<MoldView, 'name' | 'specification' | 'status'>> = {},
): MoldView => ({
  id,
  moldNumber,
  name: `模具 ${moldNumber}`,
  specification: 'SPEC-001',
  status: 'IN_SERVICE',
  ...overrides,
});

let wrapper: VueWrapper | undefined;

const mountPage = (): void => {
  wrapper = mount(MoldPage, {
    global: {
      plugins: [ElementPlus],
      stubs: { ImportExportActions: ImportExportActionsStub },
    },
    attachTo: document.body,
  });
};

const rows = (): DOMWrapper<Element>[] =>
  Array.from(document.querySelectorAll('.el-table__row')).map((el) => new DOMWrapper(el));

const bodyButton = (label: string): DOMWrapper<Element> | undefined => {
  const el = Array.from(document.querySelectorAll('button')).find((b) =>
    b.textContent?.includes(label),
  );
  return el ? new DOMWrapper(el) : undefined;
};

beforeEach(() => {
  vi.useFakeTimers();
  vi.mocked(listMolds).mockReset();
});

afterEach(() => {
  wrapper?.unmount();
  wrapper = undefined;
  document.body.innerHTML = '';
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('模具管理页（keyword 列表/分页/引入引出入口）', () => {
  it('挂载即拉首页 listMolds({page:0,size:20}) 并渲染四列', async () => {
    vi.mocked(listMolds).mockResolvedValue([
      moldOf('m1', 'M-001'),
      moldOf('m2', 'M-002', { specification: null, status: 'RETIRED' }),
    ]);
    mountPage();

    await vi.waitFor(() => expect(listMolds).toHaveBeenCalledTimes(1));
    expect(listMolds).toHaveBeenCalledWith({ page: 0, size: 20 }); // keyword 缺省不发该键
    await vi.waitFor(() => expect(rows()).toHaveLength(2));
    const firstRowText = rows()[0]!.text();
    expect(firstRowText).toContain('M-001');
    expect(firstRowText).toContain('模具 M-001');
    expect(firstRowText).toContain('SPEC-001');
    expect(firstRowText).toContain('IN_SERVICE');
    // specification 可空 → '-' 占位（tenant 页 packageId 同款先例）
    expect(rows()[1]!.text()).toContain('-');
  });

  it('keyword 输入+查询 → 以 {keyword:...} 重拉（applied 态分离：输入不即发）', async () => {
    vi.mocked(listMolds).mockResolvedValue([moldOf('m1', 'M-001')]);
    mountPage();
    await vi.waitFor(() => expect(listMolds).toHaveBeenCalledTimes(1));

    const input = document.querySelector<HTMLInputElement>('input[data-testid="keyword-input"]');
    await new DOMWrapper(input!).setValue('M-1');
    expect(listMolds).toHaveBeenCalledTimes(1); // 仅输入不触发请求（查询点击生效）

    await bodyButton('查询')!.trigger('click');
    await vi.waitFor(() => expect(listMolds).toHaveBeenCalledTimes(2));
    expect(listMolds).toHaveBeenLastCalledWith({ keyword: 'M-1', page: 0, size: 20 });
  });

  it('ImportExportActions 在场且三 props 按冻结值接线', async () => {
    vi.mocked(listMolds).mockResolvedValue([]);
    mountPage();

    const actions = wrapper!.findComponent({ name: 'ImportExportActions' });
    expect(actions.exists()).toBe(true);
    expect(actions.props('modelKey')).toBe('mold');
    expect(actions.props('importAuthority')).toBe('mold:import');
    expect(actions.props('exportAuthority')).toBe('mold:export');
  });

  it('分页：下一页以 page:1 重拉；页大小变更回首页（裸数组契约无 total）', async () => {
    vi.mocked(listMolds).mockResolvedValue(
      Array.from({ length: 20 }, (_, i) => moldOf(`m${i}`, `M-${String(i).padStart(3, '0')}`)),
    );
    mountPage();
    await vi.waitFor(() => expect(listMolds).toHaveBeenCalledTimes(1));
    // 等 promise resolve 且 20 行渲染到位（nextDisabled 由行数推导——行未渲染时按钮仍 disabled，点击会丢）
    await vi.waitFor(() => expect(rows()).toHaveLength(20));

    await bodyButton('下一页')!.trigger('click');
    await vi.waitFor(() => expect(listMolds).toHaveBeenCalledTimes(2));
    expect(listMolds).toHaveBeenLastCalledWith({ page: 1, size: 20 });

    const sizeSelect = document.querySelector<HTMLElement>('.el-select__wrapper');
    await new DOMWrapper(sizeSelect!).trigger('click');
    await vi.advanceTimersByTimeAsync(0);
    const option = Array.from(document.querySelectorAll('.el-select-dropdown__item')).find(
      (el) => el.textContent?.trim() === '50',
    );
    await new DOMWrapper(option!).trigger('click');
    await vi.waitFor(() => expect(listMolds).toHaveBeenCalledTimes(3));
    expect(listMolds).toHaveBeenLastCalledWith({ page: 0, size: 50 }); // 页大小变更回首页
  });
});
