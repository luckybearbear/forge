/**
 * exchange 域 API 形状（8 端点 URL/方法/参数；照 service.spec 的 axios-mock-adapter 方式）：
 * 单例 axios 实例上打桩，钉请求在 wire 上的形状——URL、方法、query、body——与拦截器剥壳后的返回。
 * element-plus 以 vi.mock 解耦（service 拦截器引用消息组件）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import MockAdapter from 'axios-mock-adapter';

vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: vi.fn(), warning: vi.fn() },
}));

import type { ExchangeModelSummary, ExchangeTaskDTO } from '../types';
import {
  cancelTask,
  createExport,
  createImport,
  getTask,
  listModels,
  listTasks,
  taskFileUrl,
  templateUrl,
} from '../api/exchange';
import service from '../service';

const ok = <T>(data: T) => ({ code: 'OK', message: 'ok', data });

// 编译期钉子：与后端 ExchangeTaskView 同构——行计数三字段必须是 string（Long→String 契约）
const taskDTO: ExchangeTaskDTO = {
  id: '42',
  type: 'IMPORT',
  modelKey: 'mold',
  status: 'RUNNING',
  processedRows: '3',
  successRows: '2',
  errorRows: '1',
  sourceFileId: 'f-src',
  errorReportFileId: null,
  resultFileId: null,
  errorMessage: null,
};

let mock: MockAdapter;

/** wire 形状：去掉 baseURL（/admin-api）后的 URL + 序列化 query——钉"相对路径挂在 baseURL 下"。 */
function wireUrl(config: Parameters<typeof service.getUri>[0]): string {
  return service.getUri({ ...config, baseURL: '' });
}

beforeEach(() => {
  mock = new MockAdapter(service);
});

afterEach(() => {
  mock.restore();
});

describe('查询端点（GET）', () => {
  it('listModels：GET /exchange/models，无 query，吐 data', async () => {
    const models = [
      { key: 'mold', name: '模具', type: 'IMPORT' },
      { key: 'mold', name: '模具', type: 'EXPORT' },
    ];
    mock.onGet('/exchange/models').reply(200, ok(models));

    await expect(listModels()).resolves.toEqual(models);
    expect(mock.history.get).toHaveLength(1);
    expect(wireUrl(mock.history.get[0])).toBe('/exchange/models');
    // 落在 baseURL（/admin-api）下——admin 面代理/安全链只放行此前缀
    expect(service.getUri(mock.history.get[0])).toBe('/admin-api/exchange/models');
  });

  it('listTasks：GET /exchange/tasks，过滤与分页以 query 发出', async () => {
    mock.onGet('/exchange/tasks').reply(200, ok([taskDTO]));

    await expect(
      listTasks({ type: 'IMPORT', status: 'RUNNING', page: 1, size: 20 }),
    ).resolves.toEqual([taskDTO]);
    expect(mock.history.get).toHaveLength(1);
    expect(wireUrl(mock.history.get[0])).toBe(
      '/exchange/tasks?type=IMPORT&status=RUNNING&page=1&size=20',
    );
  });

  it('listTasks：过滤缺省时仅发分页两键（不发 undefined 的 type/status）', async () => {
    mock.onGet('/exchange/tasks').reply(200, ok([]));

    await listTasks({ page: 0, size: 20 });
    expect(wireUrl(mock.history.get[0])).toBe('/exchange/tasks?page=0&size=20');
  });

  it('getTask：GET /exchange/tasks/{id}', async () => {
    mock.onGet('/exchange/tasks/42').reply(200, ok(taskDTO));

    await expect(getTask('42')).resolves.toEqual(taskDTO);
    expect(wireUrl(mock.history.get[0])).toBe('/exchange/tasks/42');
  });
});

describe('建任务端点（POST）', () => {
  it('createImport：POST /exchange/imports，multipart 含 file 与 modelKey 两键', async () => {
    mock.onPost('/exchange/imports').reply(200, ok(taskDTO));
    const file = new File(['id,name\n1,acme'], '模具.xlsx', {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    });

    await expect(createImport(file, 'mold')).resolves.toEqual(taskDTO);

    const { post } = mock.history;
    expect(post).toHaveLength(1);
    expect(wireUrl(post[0])).toBe('/exchange/imports');
    expect(post[0].data).toBeInstanceOf(FormData);
    const body = post[0].data as FormData;
    expect(body.get('modelKey')).toBe('mold');
    expect(body.get('file')).toBe(file);
    expect([...body.keys()].sort()).toEqual(['file', 'modelKey']);
    // Content-Type 不手动设：真实 xhr adapter 遇 FormData 清掉默认头、由浏览器补 multipart 边界
    // （mock 历史里留下的是 axios 的 post 默认头，非 wire 形状——此处不钉）
  });

  it('createExport：POST /exchange/exports，JSON 体 { modelKey }', async () => {
    mock
      .onPost('/exchange/exports')
      .reply(200, ok({ ...taskDTO, type: 'EXPORT', sourceFileId: null }));

    const created = await createExport('mold');
    expect(created.type).toBe('EXPORT');

    const { post } = mock.history;
    expect(post).toHaveLength(1);
    expect(wireUrl(post[0])).toBe('/exchange/exports');
    expect(JSON.parse(post[0].data as string)).toEqual({ modelKey: 'mold' });
    expect(String(post[0].headers?.['Content-Type'])).toMatch(/^application\/json/);
  });
});

describe('取消端点（PUT）', () => {
  it('cancelTask：PUT /exchange/tasks/{id}/cancel，无 body', async () => {
    mock.onPut('/exchange/tasks/42/cancel').reply(200, ok(null));

    // 拦截器剥壳后即 data：后端 Result<Void> 的 data 为 null（与 logout 同款运行时形态）
    await expect(cancelTask('42')).resolves.toBe(null);
    const { put } = mock.history;
    expect(put).toHaveLength(1);
    expect(wireUrl(put[0])).toBe('/exchange/tasks/42/cancel');
    expect(put[0].data).toBeUndefined();
  });
});

describe('DTO 同构形状（编译期）', () => {
  it('ExchangeTaskDTO：计数三字段为 string，文件 id/errorMessage 可空', () => {
    const dto: ExchangeTaskDTO = { ...taskDTO, processedRows: '0' };
    expect([dto.processedRows, dto.successRows, dto.errorRows]).toEqual(['0', '2', '1']);
    expect([dto.sourceFileId, dto.errorReportFileId, dto.resultFileId]).toEqual([
      'f-src',
      null,
      null,
    ]);
  });

  it('ExchangeModelSummary：key/name/type', () => {
    const summary: ExchangeModelSummary = { key: 'mold', name: '模具', type: 'IMPORT' };
    expect(summary.type).toBe('IMPORT');
  });
});

describe('下载 URL 拼装（只拼不发——下载走 download()）', () => {
  it('templateUrl：/exchange/models/{key}/template', () => {
    expect(templateUrl('mold')).toBe('/exchange/models/mold/template');
  });

  it('taskFileUrl：/exchange/tasks/{taskId}/files/{fileId}', () => {
    expect(taskFileUrl('42', 'f-src')).toBe('/exchange/tasks/42/files/f-src');
  });
});
