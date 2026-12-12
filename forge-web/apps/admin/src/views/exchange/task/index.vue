<script setup lang="ts">
import { computed, onMounted, onScopeDispose, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { cancelTask, listTasks, taskFileUrl } from '@forge/web-shared';
import type { ExchangeTaskDTO, ExchangeTaskStatus, ExchangeTaskType } from '@forge/web-shared';

import { saveDownload } from '@/components/exchange/downloadFile';
import { isTerminalTaskStatus } from '@/components/exchange/useTaskPolling';
import {
  EXCHANGE_TASK_STATUS_LABELS,
  EXCHANGE_TASK_STATUS_TAG_TYPES,
  EXCHANGE_TASK_TYPE_LABELS,
} from '@/enums';

/**
 * 引入引出任务中心页（菜单 seed component 串 `exchange/task/index`——authorization 域
 * V202612111000 将 `exchange:task:view` 翻转为 MENU 并补本串，页面路径与菜单字典一一对应）。
 *
 * - 查询/重置/表格范式照租户管理页（script setup + reactive 查询态 + applied 态分离——查询点击生效）；
 * - 过滤：type/status 下拉（空串=全部）；分页：仅上/下一页 + 页大小（后端裸数组契约无 total，
 *   下一页可用性=当前页行数是否满页）；行内取消（仅 PENDING/RUNNING——终态行后端恒 409，
 *   不露出必 409 的入口；409 toast 归 shared 拦截器）+ 三文件下载钮（fileId 非空才渲染，
 *   `saveDownload(taskFileUrl(id, fileId))`）；
 * - 列表轮询：当前页存在 PENDING/RUNNING 行时每 2s 重拉当前页，全终态即停；`onScopeDispose`
 *   兜底清理（同 {@link isTerminalTaskStatus} 所属 composable 的防泄漏口径）。
 */
const POLL_INTERVAL_MS = 2000;

/** 页大小可选项（裸数组契约：页大小变化回到首页）。 */
const PAGE_SIZE_OPTIONS = [10, 20, 50];

type TaskFilter = { type: ExchangeTaskType | ''; status: ExchangeTaskStatus | '' };

const loading = ref(false);
const tasks = ref<ExchangeTaskDTO[]>([]);
const page = ref(0);
const size = ref(20);

const query = reactive<TaskFilter>({ type: '', status: '' });
/** 已应用条件（查询点击生效；重置=清空并立即应用）。 */
const applied = reactive<TaskFilter>({ type: '', status: '' });

const typeOptions = Object.entries(EXCHANGE_TASK_TYPE_LABELS);
const statusOptions = Object.entries(EXCHANGE_TASK_STATUS_LABELS);

async function load(): Promise<void> {
  loading.value = true;
  try {
    tasks.value = await listTasks({
      type: applied.type || undefined,
      status: applied.status || undefined,
      page: page.value,
      size: size.value,
    });
  } catch {
    /* 失败 toast 由 shared 拦截器统一弹；保留旧列表，轮询按旧行态自愈 */
  } finally {
    loading.value = false;
  }
  schedulePollingIfOngoing();
}

/* ---- 列表轮询（进行中行在页才轮，全终态即停；卸载兜底清理） ---- */
let timer: ReturnType<typeof setTimeout> | undefined;

function stopPolling(): void {
  if (timer !== undefined) {
    clearTimeout(timer);
    timer = undefined;
  }
}

function schedulePollingIfOngoing(): void {
  stopPolling();
  if (tasks.value.some((t) => !isTerminalTaskStatus(t.status))) {
    timer = setTimeout(() => {
      timer = undefined;
      void load();
    }, POLL_INTERVAL_MS);
  }
}

onScopeDispose(stopPolling);

/* ---- 查询/重置/分页 ---- */
async function search(): Promise<void> {
  applied.type = query.type;
  applied.status = query.status;
  page.value = 0;
  await load();
}

async function resetQuery(): Promise<void> {
  query.type = '';
  query.status = '';
  applied.type = '';
  applied.status = '';
  page.value = 0;
  await load();
}

const prevDisabled = computed(() => page.value === 0);
/** 裸数组契约无 total：当前页不满页即无下一页。 */
const nextDisabled = computed(() => tasks.value.length < size.value);

async function goPrev(): Promise<void> {
  if (prevDisabled.value) return;
  page.value -= 1;
  await load();
}

async function goNext(): Promise<void> {
  if (nextDisabled.value) return;
  page.value += 1;
  await load();
}

async function onSizeChange(value: number | string): Promise<void> {
  size.value = Number(value);
  page.value = 0;
  await load();
}

/* ---- 行内取消 / 文件下载 ---- */
async function cancel(row: ExchangeTaskDTO): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确定取消该「${EXCHANGE_TASK_TYPE_LABELS[row.type]}·${row.modelKey}」任务？进行中的任务将协作式中止。`,
      '取消任务',
      { type: 'warning', confirmButtonText: '取消任务', cancelButtonText: '返回' },
    );
  } catch {
    return;
  }
  try {
    await cancelTask(row.id);
    ElMessage.success('已取消');
    await load();
  } catch {
    /* 已终态 409（EXCH-0409）toast 由 shared 拦截器统一弹 */
  }
}

async function download(row: ExchangeTaskDTO, fileId: string): Promise<void> {
  try {
    await saveDownload(taskFileUrl(row.id, fileId));
  } catch {
    /* 失败 toast 由 shared 拦截器统一弹 */
  }
}

onMounted(load);
</script>

<template>
  <div class="task-page">
    <el-card shadow="never" class="task-search">
      <el-form inline @submit.prevent>
        <el-form-item label="类型">
          <el-select v-model="query.type" class="task-select" data-testid="type-select">
            <el-option label="全部" value="" />
            <el-option
              v-for="[value, label] in typeOptions"
              :key="value"
              :label="label"
              :value="value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" class="task-select">
            <el-option label="全部" value="" />
            <el-option
              v-for="[value, label] in statusOptions"
              :key="value"
              :label="label"
              :value="value"
            />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search">查询</el-button>
          <el-button @click="resetQuery">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never">
      <template #header>
        <span>任务列表（第 {{ page + 1 }} 页，进行中任务自动刷新）</span>
      </template>
      <el-table v-loading="loading" :data="tasks" row-key="id">
        <el-table-column label="类型" width="90">
          <template #default="{ row }">
            {{ EXCHANGE_TASK_TYPE_LABELS[row.type as ExchangeTaskType] }}
          </template>
        </el-table-column>
        <el-table-column prop="modelKey" label="模型" min-width="120" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="EXCHANGE_TASK_STATUS_TAG_TYPES[row.status as ExchangeTaskStatus]">
              {{ EXCHANGE_TASK_STATUS_LABELS[row.status as ExchangeTaskStatus] }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="行数" min-width="200">
          <template #default="{ row }">
            已处理 {{ Number(row.processedRows) }} 行（成功 {{ Number(row.successRows) }} / 失败
            {{ Number(row.errorRows) }}）
          </template>
        </el-table-column>
        <el-table-column label="文件" min-width="220">
          <template #default="{ row }">
            <el-button
              v-if="row.sourceFileId"
              link
              type="primary"
              @click="download(row as ExchangeTaskDTO, row.sourceFileId)"
            >
              源文件
            </el-button>
            <el-button
              v-if="row.errorReportFileId"
              link
              type="warning"
              @click="download(row as ExchangeTaskDTO, row.errorReportFileId)"
            >
              错误报告
            </el-button>
            <el-button
              v-if="row.resultFileId"
              link
              type="success"
              @click="download(row as ExchangeTaskDTO, row.resultFileId)"
            >
              导出文件
            </el-button>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="!isTerminalTaskStatus((row as ExchangeTaskDTO).status)"
              link
              type="danger"
              @click="cancel(row as ExchangeTaskDTO)"
            >
              取消
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="task-pagination">
        <span class="task-pagination-label">页大小</span>
        <el-select class="task-select task-size" :model-value="size" @change="onSizeChange">
          <el-option
            v-for="option in PAGE_SIZE_OPTIONS"
            :key="option"
            :label="option"
            :value="option"
          />
        </el-select>
        <span>第 {{ page + 1 }} 页</span>
        <el-button :disabled="prevDisabled" @click="goPrev">上一页</el-button>
        <el-button :disabled="nextDisabled" @click="goNext">下一页</el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.task-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.task-select {
  width: 140px;
}

.task-pagination {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}

.task-size {
  width: 80px;
}
</style>
