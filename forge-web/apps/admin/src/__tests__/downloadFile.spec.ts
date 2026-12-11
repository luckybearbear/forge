import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { MockInstance } from 'vitest';
import { download } from '@forge/web-shared';

import {
  DEFAULT_DOWNLOAD_FILENAME,
  contentDispositionFilename,
  saveDownload,
} from '@/components/exchange/downloadFile';

vi.mock('@forge/web-shared', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@forge/web-shared')>();
  return { ...actual, download: vi.fn() };
});

/** jsdom 未实现 Object URL：以子类补 createObjectURL/revokeObjectURL 两个静态桩（构造器照常可用）。 */
class StubURL extends URL {
  static createObjectURL = vi.fn(() => 'blob:mock-object-url');
  static revokeObjectURL = vi.fn();
}

let clickSpy: MockInstance<typeof HTMLAnchorElement.prototype.click>;

/** 被点击的下载锚点（click 被桩掉——经 spy 记录的调用方上下文取回 `this`）。 */
const clickedAnchor = (): HTMLAnchorElement => clickSpy.mock.contexts[0] as HTMLAnchorElement;

const disposition = (filename: string): string =>
  `attachment; filename*=UTF-8''${encodeURIComponent(filename)}`;

/** download() 的最小响应替身（saveDownload 只读 data 与 headers）。 */
const responseOf = (
  data: Blob,
  headers: Record<string, string>,
): Awaited<ReturnType<typeof download>> =>
  ({ data, headers }) as unknown as Awaited<ReturnType<typeof download>>;

describe('contentDispositionFilename（Content-Disposition 两形态——Review Focus 2）', () => {
  it("filename*=UTF-8''<percent-encoded>：中文文件名正确还原", () => {
    expect(contentDispositionFilename(disposition('模板_模具.xlsx'))).toBe('模板_模具.xlsx');
    expect(
      contentDispositionFilename(`ATTACHMENT; FILENAME*=utf-8''${encodeURIComponent('导出')}.bin`),
    ).toBe('导出.bin');
  });

  it('filename* 优先：同时带回落段时取 filename*', () => {
    const header = `attachment; filename="=_import_mold.xlsx"; filename*=UTF-8''${encodeURIComponent('导入模板_mold.xlsx')}`;
    expect(contentDispositionFilename(header)).toBe('导入模板_mold.xlsx');
  });

  it('回落带引号 filename="..."（代理降级形态）', () => {
    expect(contentDispositionFilename('attachment; filename="report.xlsx"')).toBe('report.xlsx');
    expect(contentDispositionFilename('inline; filename="mold list (1).xlsx"; size=12')).toBe(
      'mold list (1).xlsx',
    );
  });

  it('回落无引号 filename=<token>（RFC 6266 token 形态）', () => {
    expect(contentDispositionFilename('attachment; filename=report.xlsx')).toBe('report.xlsx');
    expect(
      contentDispositionFilename(`attachment; filename=report.xlsx; filename*=UTF-8''%ZZ`),
    ).toBe('report.xlsx');
  });

  it('均无 → null：undefined / 空串 / 无 filename 段', () => {
    expect(contentDispositionFilename(undefined)).toBeNull();
    expect(contentDispositionFilename('')).toBeNull();
    expect(contentDispositionFilename('attachment')).toBeNull();
  });

  it('filename* 畸形（非 UTF-8 charset / 非法 percent 序列 / 空名）→ 回落 filename=，再无则 null', () => {
    expect(
      contentDispositionFilename(`attachment; filename="a.xlsx"; filename*=ISO-8859-1''caf%E9`),
    ).toBe('a.xlsx');
    expect(
      contentDispositionFilename(`attachment; filename="b.xlsx"; filename*=UTF-8''%E6%A8%A1%ZZ`),
    ).toBe('b.xlsx');
    expect(contentDispositionFilename(`attachment; filename*=UTF-8''`)).toBeNull();
  });
});

describe('saveDownload（blob → 文件名解析 → 触发保存 → 释放 Object URL）', () => {
  beforeEach(() => {
    vi.stubGlobal('URL', StubURL);
    StubURL.createObjectURL.mockClear();
    StubURL.revokeObjectURL.mockClear();
    vi.mocked(download).mockReset();
    clickSpy = vi
      .spyOn(HTMLAnchorElement.prototype, 'click') // jsdom 未实现导航：桩掉点击，只记录调用方
      .mockImplementation(() => {});
  });

  afterEach(() => {
    clickSpy.mockRestore();
    vi.unstubAllGlobals();
    document.body.innerHTML = '';
  });

  it('download(url) → a.download=Content-Disposition 解析名 → click → revokeObjectURL', async () => {
    const blob = new Blob(['xlsx-bytes'], {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    });
    vi.mocked(download).mockResolvedValue(
      responseOf(blob, { 'content-disposition': disposition('模板_模具.xlsx') }),
    );

    await saveDownload('/exchange/models/mold/template');

    expect(download).toHaveBeenCalledTimes(1);
    expect(download).toHaveBeenCalledWith('/exchange/models/mold/template');
    expect(StubURL.createObjectURL).toHaveBeenCalledTimes(1);
    expect(StubURL.createObjectURL).toHaveBeenCalledWith(blob);
    expect(clickSpy).toHaveBeenCalledTimes(1);
    expect(clickedAnchor().download).toBe('模板_模具.xlsx'); // a.download=解析名
    expect(clickedAnchor().href).toBe('blob:mock-object-url');
    await vi.waitFor(() => {
      expect(StubURL.revokeObjectURL).toHaveBeenCalledWith('blob:mock-object-url');
    });
    expect(document.querySelector('a[download]')).toBeNull(); // 触发后锚点移出文档
  });

  it('响应头缺 Content-Disposition（或不可解析）→ 文件名回落"下载文件"', async () => {
    vi.mocked(download).mockResolvedValue(responseOf(new Blob(['x']), {}));

    await saveDownload('/exchange/tasks/1/files/9');

    expect(clickSpy).toHaveBeenCalledTimes(1);
    expect(clickedAnchor().download).toBe(DEFAULT_DOWNLOAD_FILENAME);
  });
});
