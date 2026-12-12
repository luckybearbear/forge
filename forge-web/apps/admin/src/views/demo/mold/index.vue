<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { listMolds } from '@forge/web-shared';
import type { MoldView } from '@forge/web-shared';

import ImportExportActions from '@/components/exchange/ImportExportActions.vue';

/**
 * 模具管理页（菜单 seed component 串 `demo/mold/index`——demo 域 V202612111100 seed，
 * 页面路径与菜单字典一一对应；冻结计划 Task 8/tenant-admin-console-identity Task 10）。
 *
 * - 数据源：GET /molds 分页列表（keyword 可空——moldNumber/name 不分大小写 contains；
 *   裸数组契约无 total，下一页可用性=当前页行数是否满页）；
 * - 查询/重置/表格范式照任务中心页与租户管理页（script setup + reactive 查询态 +
 *   applied 态分离——查询点击生效）；keyword 缺省时不发该键（shared listMolds 契约）；
 * - 页头右侧引入引出入口：ImportExportActions（mold 模型三 props 照冻结 Interfaces 原文接线，
 *   双码可见性/模板下载/导入导出弹窗承接均组件内闭环，导入导出完成后任务进度由其内
 *   TaskProgressDialog 承接）。
 */
const PAGE_SIZE_OPTIONS = [10, 20, 50];

const loading = ref(false);
const molds = ref<MoldView[]>([]);
const page = ref(0);
const size = ref(20);

const query = reactive({ keyword: '' });
/** 已应用条件（查询点击生效；重置=清空并立即应用）。 */
const applied = reactive({ keyword: '' });

async function load(): Promise<void> {
  loading.value = true;
  try {
    molds.value = await listMolds({
      keyword: applied.keyword || undefined,
      page: page.value,
      size: size.value,
    });
  } catch {
    /* 失败 toast 由 shared 拦截器统一弹；保留旧列表 */
  } finally {
    loading.value = false;
  }
}

/* ---- 查询/重置/分页 ---- */
async function search(): Promise<void> {
  applied.keyword = query.keyword.trim();
  page.value = 0;
  await load();
}

async function resetQuery(): Promise<void> {
  query.keyword = '';
  applied.keyword = '';
  page.value = 0;
  await load();
}

const prevDisabled = computed(() => page.value === 0);
/** 裸数组契约无 total：当前页不满页即无下一页。 */
const nextDisabled = computed(() => molds.value.length < size.value);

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

onMounted(load);
</script>

<template>
  <div class="mold-page">
    <el-card shadow="never" class="mold-search">
      <el-form inline @submit.prevent>
        <el-form-item label="关键字">
          <el-input
            v-model="query.keyword"
            class="mold-keyword"
            placeholder="模具编号 / 名称"
            clearable
            data-testid="keyword-input"
            @keyup.enter="search"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search">查询</el-button>
          <el-button @click="resetQuery">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never">
      <template #header>
        <div class="mold-toolbar">
          <span>模具列表（第 {{ page + 1 }} 页）</span>
          <ImportExportActions
            model-key="mold"
            import-authority="mold:import"
            export-authority="mold:export"
          />
        </div>
      </template>
      <el-table v-loading="loading" :data="molds" row-key="id">
        <el-table-column prop="moldNumber" label="模具编号" min-width="140" />
        <el-table-column prop="name" label="名称" min-width="160" />
        <el-table-column label="规格" min-width="140">
          <template #default="{ row }">{{ (row as MoldView).specification ?? '-' }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="180" />
      </el-table>

      <div class="mold-pagination">
        <span class="mold-pagination-label">页大小</span>
        <el-select class="mold-select mold-size" :model-value="size" @change="onSizeChange">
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
.mold-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.mold-keyword {
  width: 220px;
}

.mold-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.mold-pagination {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}

.mold-select {
  width: 140px;
}

.mold-size {
  width: 80px;
}
</style>
