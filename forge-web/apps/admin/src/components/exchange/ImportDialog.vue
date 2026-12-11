<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { UploadFile, UploadRawFile, UploadUserFile } from 'element-plus';
import { ElMessage } from 'element-plus';
import { createImport, listModels } from '@forge/web-shared';
import type { ExchangeModelSummary, ExchangeTaskDTO } from '@forge/web-shared';

/**
 * 通用导入弹窗（ImportExportActions 内嵌）：el-upload 手动模式（`:auto-upload="false"`、
 * `:limit="1"`、`accept=".xlsx,.xls"`）——确认钮 `createImport(file, modelKey)` → emit
 * `created` → 父级关本弹窗、开进度弹窗。
 *
 * modelKey 缺省时（独立使用形态）打开即拉 `listModels()` 过滤 `type==='IMPORT'` 下拉选择；
 * 非白名单文件（.xlsm 等）后端回 415——toast 由 shared 拦截器统一弹。
 *
 * 现状提示：admin 面 `/admin-api/exchange/**` 端点随"租户身份进管理台"裁定裁缓 v2，尚不存在——
 * 本组件是组件资产（单测 mock API 层），不应挂到菜单/路由上。
 */
const visible = defineModel<boolean>({ default: false });

const props = defineProps<{ modelKey?: string }>();

const emit = defineEmits<{ created: [task: ExchangeTaskDTO] }>();

const importableModels = ref<ExchangeModelSummary[]>([]);
const selectedModelKey = ref('');
const fileList = ref<UploadUserFile[]>([]);
const submitting = ref(false);

/** modelKey 未指定 → 用户需从 IMPORT 侧模型下拉里选（独立使用形态）。 */
const needModelPick = computed(() => !props.modelKey);
const effectiveModelKey = computed(() => props.modelKey ?? selectedModelKey.value);
const file = computed<File | undefined>(() => fileList.value[0]?.raw);

watch(
  visible,
  async (open) => {
    if (!open) return;
    fileList.value = [];
    selectedModelKey.value = '';
    if (needModelPick.value && importableModels.value.length === 0) {
      const models = await listModels();
      importableModels.value = models.filter((model) => model.type === 'IMPORT');
    }
  },
  { immediate: true }, // 挂载即打开（modelValue 初始 true）同样要装载
);

function handleChange(uploadFile: UploadFile): void {
  fileList.value = [uploadFile]; // 手动模式只做记录，不发起上传
}

/** `:limit="1"` 的第二次选择：以新文件顶掉旧文件。 */
function handleExceed(files: File[]): void {
  const next = files[0] as UploadRawFile | undefined;
  if (!next) return;
  fileList.value = [{ name: next.name, raw: next }];
}

async function handleConfirm(): Promise<void> {
  if (!effectiveModelKey.value) {
    ElMessage.warning('请先选择模型');
    return;
  }
  if (!file.value) {
    ElMessage.warning('请先选择文件');
    return;
  }
  submitting.value = true;
  try {
    const task = await createImport(file.value, effectiveModelKey.value);
    visible.value = false; // 成功即关本弹窗（进度弹窗由父级打开）
    emit('created', task);
  } catch {
    /* 失败 toast 由 shared 拦截器统一弹（415 宏拒绝等业务码不按码分支） */
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="导入" width="480px" append-to-body>
    <el-form label-width="90px">
      <el-form-item v-if="needModelPick" label="模型">
        <el-select v-model="selectedModelKey" placeholder="请选择导入模型" style="width: 100%">
          <el-option
            v-for="model in importableModels"
            :key="model.key"
            :label="model.name"
            :value="model.key"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="文件">
        <el-upload
          v-model:file-list="fileList"
          :auto-upload="false"
          :limit="1"
          accept=".xlsx,.xls"
          :on-change="handleChange"
          :on-exceed="handleExceed"
        >
          <el-button>选择文件</el-button>
        </el-upload>
        <span v-if="file" class="import-file-name">{{ file.name }}</span>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleConfirm">开始导入</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.import-file-name {
  margin-left: 8px;
  color: var(--el-text-color-secondary);
}
</style>
