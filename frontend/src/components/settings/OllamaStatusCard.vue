<script setup>
/**
 * Ollama 连接与模型选择卡片（PHASE 6-D-3）。
 *
 * 只负责展示与发出意图（`refresh` / `submit`），**不**自己发请求、**不**自己轮询、
 * **不**判断 Q&A READY——数据与轮询全部由设置页持有的控制器负责（props 传入）。
 *
 * 展示约束：
 * - 当前配置模型不在已安装列表时，明确显示"当前配置值 + 缺失"，**不**自动替换为其他模型；
 * - 模型下拉只列后端 `/api/tags` 返回的已安装模型，不提供下载/拉取/删除入口；
 * - 提交中禁用选择与按钮（并在控制器层再次阻止重复提交）。
 */
import { computed, ref, watch } from 'vue'

const props = defineProps({
  /** 后端快照的展示映射（见 ollamaStatusView.js） */
  view: { type: Object, required: true },
  /** 控制器状态（只读使用） */
  status: { type: Object, required: true }
})

const emit = defineEmits(['refresh', 'submit'])

/** 用户在页面上选择的候选模型（与"当前配置模型"分开保存）。 */
const selected = ref('')

const configuredModel = computed(() => props.view?.config?.model || '')
const installed = computed(() => props.view?.models?.installed || [])
const listAvailable = computed(() => props.view?.models?.listAvailable === true)
const configuredMissing = computed(() => props.view?.models?.configuredModelExists === false)
const submitting = computed(() => props.status?.submitting === true)
const refreshing = computed(() => props.status?.refreshing === true)
const disabled = computed(() => !listAvailable.value || installed.value.length === 0)

/** 提交按钮是否可点：必须选了模型、未在提交中、且列表可读。 */
const canSubmit = computed(
  () => !disabled.value && !submitting.value && selected.value.trim() !== ''
)

// 首次拿到快照（或当前配置变化）时，用"当前配置模型"预填选择框；
// 若当前配置模型不在列表里，选择框保持为空且不替换成别的模型。
watch(
  [installed, configuredModel],
  () => {
    if (selected.value && installed.value.includes(selected.value)) return
    selected.value = installed.value.includes(configuredModel.value) ? configuredModel.value : ''
  },
  { immediate: true }
)

function onRefresh() {
  if (refreshing.value) return
  emit('refresh')
}

function onSubmit() {
  if (!canSubmit.value) return
  emit('submit', selected.value)
}

const submitError = computed(() => props.status?.submitError || null)
const submitResult = computed(() => props.status?.submitResult || null)
const lastLoadedAt = computed(() => props.status?.lastLoadedAt || null)

function formatTime(value) {
  if (!value) return '—'
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleTimeString()
}
</script>

<template>
  <section class="card">
    <header class="card__header">
      <div>
        <h3 class="card__title">Ollama 服务与模型</h3>
        <p class="card__desc">
          只读取后端状态；不会自动下载、删除或拉取模型，也不会修改 Ollama 自身配置。
        </p>
      </div>
      <div class="card__actions">
        <span class="card__time">最近刷新：{{ formatTime(lastLoadedAt) }}</span>
        <el-button size="small" :loading="refreshing" @click="onRefresh">重新检测</el-button>
      </div>
    </header>

    <el-alert
      v-if="view.hasSnapshot"
      class="card__alert"
      :type="view.tone === 'success' ? 'success' : view.tone === 'danger' ? 'error' : view.tone"
      :closable="false"
      show-icon
      :title="view.title"
    >
      <div class="card__alert-body">
        {{ view.summary }}
        <span v-if="view.reason" class="card__reason">后端原因：{{ view.reason }}</span>
      </div>
    </el-alert>

    <el-descriptions v-if="view.recognized" class="card__desc-table" :column="2" border size="small">
      <el-descriptions-item label="连接状态">
        <span>{{ view.connection.label }}</span>
        <el-tag size="small" class="tag-gap" :type="view.connection.reachable ? 'success' : 'warning'">
          {{ view.connection.state }}
        </el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="Ollama 版本">
        {{ view.connection.version || '—' }}
      </el-descriptions-item>
      <el-descriptions-item label="服务地址">
        {{ view.config.baseUrl || '—' }}
      </el-descriptions-item>
      <el-descriptions-item label="代理策略">
        {{ view.config.proxyMode || '—' }}
        <span v-if="view.config.proxySource" class="card__muted">（来源 {{ view.config.proxySource }}）</span>
      </el-descriptions-item>
      <el-descriptions-item label="当前配置模型">
        <code class="mono">{{ view.config.model || '—' }}</code>
        <el-tag
          size="small"
          class="tag-gap"
          :type="view.models.configuredModelExists === true ? 'success' : 'warning'"
        >
          {{ view.config.modelLabel }}
        </el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="已安装模型">
        {{ view.models.label }}
      </el-descriptions-item>
    </el-descriptions>

    <div v-if="view.recognized" class="model-box">
      <div class="model-box__row">
        <label class="model-box__label" for="ollama-model-select">选择已安装模型</label>
        <el-select
          id="ollama-model-select"
          v-model="selected"
          class="model-box__select"
          :disabled="disabled || submitting"
          :placeholder="disabled ? '模型列表不可用，无法选择' : '请选择已安装模型'"
          size="default"
        >
          <el-option v-for="name in installed" :key="name" :label="name" :value="name" />
        </el-select>
        <el-button type="primary" :loading="submitting" :disabled="!canSubmit" @click="onSubmit">
          切换模型
        </el-button>
      </div>

      <p v-if="configuredMissing" class="model-box__warn">
        当前配置的模型为 <code class="mono">{{ configuredModel || '（空）' }}</code>，
        但它不在已安装列表中；本应用不会自动下载模型，请安装该模型或在上面选择其他已安装模型。
      </p>
      <p v-else-if="!listAvailable" class="model-box__warn">
        模型列表读取失败，无法确认当前模型是否存在，也无法选择模型。
      </p>
      <p v-else-if="installed.length === 0" class="model-box__warn">
        已连接 Ollama，但没有任何可用模型。
      </p>
      <p v-else-if="selected && selected === configuredModel" class="model-box__hint">
        当前选择就是正在使用的模型；提交后后端仍会重新校验模型是否存在并核验一致性。
      </p>
    </div>

    <el-alert
      v-if="submitResult"
      class="card__alert"
      type="success"
      :closable="false"
      show-icon
      title="模型切换成功"
    >
      <div class="card__alert-body">
        已切换到 <code class="mono">{{ submitResult.model }}</code>（原模型
        <code class="mono">{{ submitResult.previousModel }}</code>）。
        <br />
        运行时模型：<code class="mono">{{ submitResult.runtimeModel }}</code>
        · 持久化模型：<code class="mono">{{ submitResult.persistedModel }}</code>
        · 一致性已核验：{{ submitResult.verified ? '是' : '否' }}
        <span class="card__muted">（证据来源 {{ submitResult.runtimeObservedBy }}）</span>
      </div>
    </el-alert>

    <el-alert
      v-if="submitError"
      class="card__alert"
      :type="submitError.severe ? 'error' : 'warning'"
      :closable="false"
      show-icon
      :title="submitError.title"
    >
      <div class="card__alert-body">
        {{ submitError.detail }}
        <span v-if="submitError.code" class="card__muted">（错误码 {{ submitError.code }}）</span>
        <span v-if="submitError.severe" class="card__severe">
          该状态已阻止"问答可用"的判定，请按上文提示处理后重新检测。
        </span>
      </div>
    </el-alert>
  </section>
</template>

<style scoped>
.card {
  background: #ffffff;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  padding: 20px 24px 24px;
}

.card__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.card__title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: #111827;
}

.card__desc {
  margin: 6px 0 0;
  font-size: 13px;
  color: #6b7280;
}

.card__actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.card__time {
  font-size: 12px;
  color: #9ca3af;
}

.card__alert {
  margin-bottom: 12px;
}

.card__alert-body {
  margin-top: 2px;
  font-size: 13px;
  line-height: 1.7;
}

.card__reason {
  display: block;
  color: #b45309;
}

.card__severe {
  display: block;
  margin-top: 4px;
  color: #b91c1c;
  font-weight: 600;
}

.card__desc-table {
  margin-bottom: 16px;
}

.card__muted {
  color: #9ca3af;
  font-size: 12px;
}

.tag-gap {
  margin-left: 8px;
}

.mono {
  font-family: 'JetBrains Mono', Consolas, 'Courier New', monospace;
  font-size: 12.5px;
}

.model-box {
  border-top: 1px solid #f3f4f6;
  padding-top: 16px;
}

.model-box__row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.model-box__label {
  font-size: 13px;
  color: #374151;
}

.model-box__select {
  min-width: 260px;
}

.model-box__warn {
  margin: 10px 0 0;
  font-size: 13px;
  color: #b45309;
  line-height: 1.7;
}

.model-box__hint {
  margin: 10px 0 0;
  font-size: 12px;
  color: #9ca3af;
}
</style>
