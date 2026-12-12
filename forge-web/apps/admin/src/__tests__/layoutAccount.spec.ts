import { afterEach, describe, expect, it } from 'vitest';
import { mount } from '@vue/test-utils';
import { nextTick } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import { createRouter, createMemoryHistory } from 'vue-router';
import type { Router } from 'vue-router';
import { defineComponent, h } from 'vue';
import ElementPlus from 'element-plus';

import Layout from '@/layouts/Layout.vue';
import { useUserStore } from '@/store/user';
import type { MeResponse } from '@forge/web-shared';

/** 集成测试桩组件（RouterView 占位，规避 one-component-per-file 告警）。 */
const RouteStub = defineComponent({ name: 'RouteStub', render: () => h('div') });

const makeRouter = (): Router => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/', component: RouteStub }],
  });
  return router;
};

const meOf = (me: Partial<MeResponse>): MeResponse => ({
  userId: 'u1',
  tenantId: null,
  userType: 'PLATFORM',
  authorities: ['PLATFORM'],
  username: null,
  ...me,
});

/** Layout 挂载（真实 router/pinia/ElementPlus 装配），返回后断言 ready。 */
const mountLayout = async (me: MeResponse | null) => {
  setActivePinia(createPinia());
  useUserStore().me = me;
  const router = makeRouter();
  await router.push('/');
  await router.isReady();
  const wrapper = mount(Layout, { global: { plugins: [ElementPlus, router] } });
  await nextTick();
  return wrapper;
};

/**
 * 布局显示名（tenant-admin-console-identity Task 3）：账号区消费 me.username（后端查表回填）——
 * 平台管理员显示平台账号名、租户用户显示租户用户名；username 为 null（主体不存在的防御态）
 * 回退 '-'。不再用 me.userId 充账号显示（web-foundation 遗留 Minor 清理）。
 */
describe('Layout 账号显示名（me.username 贯通）', () => {
  afterEach(() => {
    document.body.innerHTML = '';
  });

  it('me.username 非空：账号区渲染 username（非 userId）', async () => {
    const wrapper = await mountLayout(meOf({ username: 'tenant-admin' }));
    const account = wrapper.find('.layout-account');
    expect(account.exists()).toBe(true);
    expect(account.text()).toContain('tenant-admin');
    expect(account.text()).not.toContain('u1');
    wrapper.unmount();
  });

  it('me.username 为 null（防御态）：回退 "-"，userId 不外显', async () => {
    const wrapper = await mountLayout(meOf({ username: null }));
    const account = wrapper.find('.layout-account');
    expect(account.exists()).toBe(true);
    expect(account.text()).toContain('-');
    expect(account.text()).not.toContain('u1');
    wrapper.unmount();
  });

  it('me 未装配（null）：回退 "-"，userId 不外显', async () => {
    const wrapper = await mountLayout(null);
    const account = wrapper.find('.layout-account');
    expect(account.exists()).toBe(true);
    expect(account.text()).toContain('-');
    expect(account.text()).not.toContain('u1');
    wrapper.unmount();
  });
});
