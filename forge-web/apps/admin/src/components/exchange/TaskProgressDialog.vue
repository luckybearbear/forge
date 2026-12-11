<script setup lang="ts">
import { computed, watch } from 'vue';
import { getTask, taskFileUrl } from '@forge/web-shared';
import type { ExchangeTaskDTO } from '@forge/web-shared';

import { isTerminalTaskStatus, useTaskPolling } from './useTaskPolling';
import { saveDownload } from './downloadFile';
import { EXCHANGE_TASK_STATUS_LABELS, EXCHANGE_TASK_STATUS_TAG_TYPES } from '@/enums';

/**
 * 任务进度弹窗（ImportExportActions 的导入/进度承接）：v-model 可见性——打开即
 * `useTaskPolling(getTask).start(initial.id)` 轮询（每 2s，见终态即停；关闭/卸载即停——
 * Review Focus 3 轮询泄漏），关闭即 stop。
 *
 * 渲染：状态 tag（颜色分组见 {@link EXCHANGE_TASK_STATUS_TAG_TYPES}）+ 行数计数
 * `已处理 N 行（成功 S / 失败 E）`——N/S/E 取 `Number(task.processedRows)` 等（DTO 三字段是
 * Long→String 契约的 string，此处才转数值显示）；终态按非空 fileId 渲染下载钮
 * （sourceFileId→源文件 / errorReportFileId→错误报告 / resultFileId→导出文件，点击
 * `saveDownload(taskFileUrl(task.id, fileId))`）；FAILED 另示 errorMessage。
 *
 * 现状提示：admin 面 `/admin-api/exchange/**` 端点随"租户身份进管理台"裁定裁缓 v2，尚不存在——
 * 本组件是组件资产（单测 mock API 层），不应挂到菜单/路由上。
 */
const visible = defineModel<boolean>({ default: false });

const props = defineProps<{ initial: ExchangeTaskDTO }>();

const { task, start, stop } = useTaskPolling(getTask);

/** 轮询响应前以上下文传入的快照渲染，首拉响应后覆盖。 */
const current = computed<ExchangeTaskDTO>(() => task.value ?? props.initial);

const rowProcessed = computed(() => Number(current.value.processedRows));
const rowSuccess = computed(() => Number(current.value.successRows));
const rowError = computed(() => Number(current.value.errorRows));

interface DownloadItem {
  label: string;
  fileId: string;
}

/** 终态且非空 fileId 才出下载钮（进行中/无产物形态返回空数组）。 */
const downloadItems = computed<DownloadItem[]>(() => {
  const view = current.value;
  if (!isTerminalTaskStatus(view.status)) return [];
  const items: DownloadItem[] = [];
  if (view.sourceFileId) items.push({ label: '源文件', fileId: view.sourceFileId });
  if (view.errorReportFileId) items.push({ label: '错误报告', fileId: view.errorReportFileId });
  if (view.resultFileId) items.push({ label: '导出文件', fileId: view.resultFileId });
  return items;
});

// 打开（挂载）即 start 轮询，关闭即 stop（弹窗关闭后定时器须停——Review Focus 3）
watch(
  visible,
  (open) => {
    if (open) start(props.initial.id);
    else stop();
  },
  { immediate: true },
);

async function handleDownload(item: DownloadItem): Promise<void> {
  try {
    await saveDownload(taskFileUrl(current.value.id, item.fileId));
  } catch {
    /* 失败 toast 由 shared 拦截器统一弹 */
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="任务进度" width="520px" append-to-body>
    <p>
      <el-tag :type="EXCHANGE_TASK_STATUS_TAG_TYPES[current.status]">
        {{ EXCHANGE_TASK_STATUS_LABELS[current.status] }}
      </el-tag>
    </p>
    <p>已处理 {{ rowProcessed }} 行（成功 {{ rowSuccess }} / 失败 {{ rowError }}）</p>
    <p v-if="current.status === 'FAILED' && current.errorMessage">
      错误信息：{{ current.errorMessage }}
    </p>
    <p v-if="downloadItems.length > 0">
      <el-button
        v-for="item in downloadItems"
        :key="item.fileId"
        type="primary"
        link
        @click="handleDownload(item)"
      >
        {{ item.label }}
      </el-button>
    </p>
  </el-dialog>
</template>
