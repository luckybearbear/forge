<script setup lang="ts">
import { computed, ref } from 'vue';
import { createExport, templateUrl } from '@forge/web-shared';
import type { ExchangeTaskDTO } from '@forge/web-shared';

import { saveDownload } from './downloadFile';
import ImportDialog from './ImportDialog.vue';
import TaskProgressDialog from './TaskProgressDialog.vue';
import { checkPermission } from '@/store/permission';
import { useUserStore } from '@/store/user';

/**
 * 通用引入引出按钮组（接入模块的页头入口）：下载模板 / 导入 / 导出三钮。
 *
 * 可见性为逐按钮**双码与**（Global Constraints：checkPermission 是任一命中语义——
 * 双码各查一次取与）：模板钮 `exchange:task:view ∧ importAuthority`、导入钮
 * `exchange:import ∧ importAuthority`、导出钮 `exchange:export ∧ exportAuthority`。
 * PLATFORM 主体按 checkPermission 超级语义恒可见（租户身份进管理台后复用）。
 *
 * 事件 `imported(task)` 承载"任务已创建"（导入确认/导出发起两条路径同事件，命名沿用计划）。
 * 导入/导出两条创建路径均在组件内开 TaskProgressDialog 承接进度（spec §3 流向：导出点击→
 * 直接建任务→TaskProgressDialog；Task 6 评审 Important 1 补齐导出承接）。
 *
 * 现状：admin 面 `/admin-api/exchange/**` 端点已由 ExchangeAdminController 兑现（tenant 计划
 * Task 6），本组件已挂接到菜单/路由页面（模具管理页 `demo/mold/index`，tenant 计划 Task 10）。
 */
const props = defineProps<{
  /** 接入模块的 exchange 模型 key（如 mold）。 */
  modelKey: string;
  /** 模型级导入权限码（如 mold:import）——模板/导入钮的第二码。 */
  importAuthority: string;
  /** 模型级导出权限码（如 mold:export）——导出钮的第二码。 */
  exportAuthority: string;
}>();

const emit = defineEmits<{ imported: [task: ExchangeTaskDTO] }>();

const userStore = useUserStore();

const canDownloadTemplate = computed(
  () =>
    checkPermission(userStore.authorities, 'exchange:task:view') &&
    checkPermission(userStore.authorities, props.importAuthority),
);
const canImport = computed(
  () =>
    checkPermission(userStore.authorities, 'exchange:import') &&
    checkPermission(userStore.authorities, props.importAuthority),
);
const canExport = computed(
  () =>
    checkPermission(userStore.authorities, 'exchange:export') &&
    checkPermission(userStore.authorities, props.exportAuthority),
);

const importVisible = ref(false);
const progressVisible = ref(false);
const progressTask = ref<ExchangeTaskDTO | null>(null);

async function handleTemplate(): Promise<void> {
  try {
    await saveDownload(templateUrl(props.modelKey));
  } catch {
    /* 失败 toast 由 shared 拦截器统一弹 */
  }
}

/** 导出发起 → 同导入路径开进度弹窗承接（spec §3 流向：导出点击→直接建任务→TaskProgressDialog）。 */
async function handleExport(): Promise<void> {
  try {
    const task = await createExport(props.modelKey);
    progressTask.value = task;
    progressVisible.value = true;
    emit('imported', task);
  } catch {
    /* 失败 toast 由 shared 拦截器统一弹（模型未注册等业务码不按码分支） */
  }
}

/** 导入确认 → 关导入弹窗、开进度弹窗（ImportDialog 的父级职责），并同 emit imported。 */
function handleImportCreated(task: ExchangeTaskDTO): void {
  importVisible.value = false;
  progressTask.value = task;
  progressVisible.value = true;
  emit('imported', task);
}
</script>

<template>
  <el-button v-if="canDownloadTemplate" @click="handleTemplate">下载模板</el-button>
  <el-button v-if="canImport" type="primary" @click="importVisible = true">导入</el-button>
  <el-button v-if="canExport" type="primary" @click="handleExport">导出</el-button>
  <ImportDialog v-model="importVisible" :model-key="modelKey" @created="handleImportCreated" />
  <TaskProgressDialog
    v-if="progressTask"
    :key="progressTask.id"
    v-model="progressVisible"
    :initial="progressTask"
  />
</template>
