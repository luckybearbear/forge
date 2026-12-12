/**
 * mold 域 API 形状（单端点；照 exchange.spec 的 axios-mock-adapter 方式）：
 * 钉请求在 wire 上的形状——URL、方法、query——与拦截器剥壳后的返回。
 * element-plus 以 vi.mock 解耦（service 拦截器引用消息组件）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import MockAdapter from 'axios-mock-adapter';

vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: vi.fn(), warning: vi.fn() },
}));

import type { MoldView } from '../types';
import { listMolds } from '../api/mold';
import service from '../service';

const ok = <T>(data: T) => ({ code: 'OK', message: 'ok', data });

// 编译期钉子：与后端 MoldView 同构——specification 可空；id 本为 String UUID（无数值形态）
const mold: MoldView = {
  id: 'm1',
  moldNumber: 'M-001',
  name: '注塑模具一号',
  specification: 'SPEC-001',
  status: 'IN_SERVICE',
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

describe('listMolds（GET /molds）', () => {
  it('keyword 过滤与分页以 query 发出，吐 data', async () => {
    mock.onGet('/molds').reply(200, ok([mold]));

    await expect(listMolds({ keyword: 'M-1', page: 1, size: 20 })).resolves.toEqual([mold]);
    expect(mock.history.get).toHaveLength(1);
    expect(wireUrl(mock.history.get[0])).toBe('/molds?keyword=M-1&page=1&size=20');
    // 落在 baseURL（/admin-api）下——admin 面代理/安全链只放行此前缀
    expect(service.getUri(mock.history.get[0])).toBe('/admin-api/molds?keyword=M-1&page=1&size=20');
  });

  it('keyword 缺省时仅发分页两键（不发 undefined 的 keyword）', async () => {
    mock.onGet('/molds').reply(200, ok([]));

    await expect(listMolds({ page: 0, size: 20 })).resolves.toEqual([]);
    expect(wireUrl(mock.history.get[0])).toBe('/molds?page=0&size=20');
  });
});
