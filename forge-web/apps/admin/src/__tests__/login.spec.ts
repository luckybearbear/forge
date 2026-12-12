import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mount } from '@vue/test-utils';
import { nextTick } from 'vue';
import ElementPlus from 'element-plus';

import Login from '@/views/login/index.vue';
import {
  getAccessToken,
  getRememberedUsername,
  login,
  setRememberedUsername,
} from '@forge/web-shared';

// push 桩须单例：useRouter() 每次调用返回同一 mock（组件与断言侧共享）
const { pushMock } = vi.hoisted(() => ({ pushMock: vi.fn().mockResolvedValue(undefined) }));

vi.mock('vue-router', () => ({
  useRoute: () => ({ query: {} as Record<string, string> }),
  useRouter: () => ({ push: pushMock }),
}));

vi.mock('@forge/web-shared', async (importOriginal) => {
  // cache 封装用真实实现（localStorage 在 jsdom 可用，getRememberedUsername 等经展开透传）
  // ——只 mock 网络 API：login
  const actual = await importOriginal<typeof import('@forge/web-shared')>();
  return { ...actual, login: vi.fn() };
});

const loginResponse = {
  token: 'tok-login',
  expiresAt: new Date(Date.now() + 60_000).toISOString(),
  userId: 'u-admin',
  tenantId: null,
};

/**
 * 登录页记住我（Task 4 补测——Task 3 无登录页 spec）：只存账号不存密码（shared cache 层
 * TTL/清空语义已由 cache.spec 覆盖，此处钉页面接线）；顺带钉成功流缺省跳 /dashboard。
 */
describe('登录页记住我（只存账号）', () => {
  let wrapper: ReturnType<typeof mount>;

  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    vi.mocked(login).mockReset();
  });

  afterEach(() => {
    wrapper?.unmount();
  });

  async function mountLogin(): Promise<void> {
    wrapper = mount(Login, { global: { plugins: [ElementPlus] }, attachTo: document.body });
    await nextTick();
  }

  async function fillAndSubmit(remember: boolean): Promise<void> {
    // 账号/密码按 autocomplete 属性寻址（Task 4 起表单首位是可选租户编码框，序号不稳）
    await wrapper.find('input[autocomplete="username"]').setValue('admin');
    await wrapper.find('input[autocomplete="current-password"]').setValue('Admin@123');
    const checkbox = wrapper.find('input[type="checkbox"]');
    if (remember !== (checkbox.element as HTMLInputElement).checked) {
      await checkbox.setValue(remember);
    }
    await wrapper.find('button.login-submit').trigger('click');
    await vi.waitFor(() => expect(login).toHaveBeenCalledTimes(1));
  }

  it('勾选记住我：登录成功只存账号（裸账号串，无密码字段），token 按 expiresAt 入存', async () => {
    vi.mocked(login).mockResolvedValue(loginResponse);
    await mountLogin();
    await fillAndSubmit(true);

    expect(login).toHaveBeenCalledWith({ username: 'admin', password: 'Admin@123' });
    expect(getRememberedUsername()).toBe('admin');
    // 只存账号：localStorage 原始值即账号串（web-storage-cache 包装仅附 TTL 元数据）——无密码
    const raw = localStorage.getItem('REMEMBER_USERNAME') ?? '';
    expect(raw).toContain('admin');
    expect(raw).not.toContain('Admin@123');
    expect(getAccessToken()).toBe('tok-login');
  });

  it('未勾选记住我：登录成功清除既有记住账号（改主意语义）', async () => {
    setRememberedUsername('legacy-user'); // 既有记住账号在场（真实 cache 实现）
    vi.mocked(login).mockResolvedValue(loginResponse);
    await mountLogin();
    await fillAndSubmit(false);

    expect(getRememberedUsername()).toBeNull();
  });

  it('无 redirect 参数：登录成功缺省跳 /dashboard', async () => {
    vi.mocked(login).mockResolvedValue(loginResponse);
    await mountLogin();
    await fillAndSubmit(true);

    expect(pushMock).toHaveBeenCalledWith('/dashboard');
  });
});

/**
 * 登录页可选租户编码（tenant-admin-console-identity Task 4）：双身份入口——租户管理员填
 * 租户编码走 MEMBER 全语义（后端 /auth/login 分流），平台管理员留空走平台路径。
 * 页面契约：填了 → payload 含 `tenantCode`；留空 → payload **不含该键**（非空串占位，
 * 与后端 record null/空白=平台路径对齐）；可选字段无校验规则，缺省不阻塞提交。
 */
describe('登录页可选租户编码（双身份入口）', () => {
  // 租户编码输入框按 placeholder 寻址（表单首个输入框，位于账号上方）
  const tenantInput = () => wrapper.find('input[placeholder="租户编码（平台管理员留空）"]');
  let wrapper: ReturnType<typeof mount>;

  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    vi.mocked(login).mockReset();
  });

  afterEach(() => {
    wrapper?.unmount();
  });

  async function mountLogin(): Promise<void> {
    wrapper = mount(Login, { global: { plugins: [ElementPlus] }, attachTo: document.body });
    await nextTick();
  }

  async function fillCredentialsAndSubmit(): Promise<void> {
    // 账号/密码按 autocomplete 属性寻址（不依赖表单输入框序号）
    await wrapper.find('input[autocomplete="username"]').setValue('admin');
    await wrapper.find('input[autocomplete="current-password"]').setValue('Admin@123');
    await wrapper.find('button.login-submit').trigger('click');
    await vi.waitFor(() => expect(login).toHaveBeenCalledTimes(1));
  }

  it('填租户编码提交：payload 含 tenantCode（MEMBER 全语义）', async () => {
    vi.mocked(login).mockResolvedValue(loginResponse);
    await mountLogin();

    expect(tenantInput().exists()).toBe(true);
    await tenantInput().setValue('t1');
    await fillCredentialsAndSubmit();

    expect(login).toHaveBeenCalledWith({
      username: 'admin',
      password: 'Admin@123',
      tenantCode: 't1',
    });
  });

  it('租户编码留空提交：payload 不含 tenantCode 键（非空串占位）', async () => {
    vi.mocked(login).mockResolvedValue(loginResponse);
    await mountLogin();

    expect(tenantInput().exists()).toBe(true);
    // 留空（含输入后清空）都不随 payload 上送
    await tenantInput().setValue('  ');
    await fillCredentialsAndSubmit();

    const payload = vi.mocked(login).mock.calls[0]?.[0];
    expect(payload).toEqual({ username: 'admin', password: 'Admin@123' });
    expect(payload).not.toHaveProperty('tenantCode');
  });

  it('可选字段缺省不阻塞表单校验：仅账号密码即可提交且无校验错误', async () => {
    vi.mocked(login).mockResolvedValue(loginResponse);
    await mountLogin();

    await fillCredentialsAndSubmit();

    expect(login).toHaveBeenCalledTimes(1);
    expect(wrapper.find('.el-form-item__error').exists()).toBe(false);
  });
});
