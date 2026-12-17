<script setup>
/**
 * Q&A READY 与一致性卡片（PHASE 6-D-3）。
 *
 * **只展示后端结论**：`Q&A READY` 徽章的值直接取自 `qa.ready`（经 `view.qaReady`），
 * 页面不根据"能连上""模型列表有内容"等条件自行推断。
 *
 * 展示内容：Q&A READY 徽章、阻断原因、四项预检查明细、配置模型 vs 运行时模型一致性、
 * 启动同步状态、一致性异常标记、上次状态查询失败原因。
 */
import { computed } from 'vue'

const props = defineProps({
  view: { type: Object, required: true },
  status: { type: Object, required: true }
})

const qaReady = computed(() => props.view?.qaReady === true)
const checks = computed(() => props.view?.checks || [])
const consistency = computed(() => props.view?.consistency || {})
const statusError = computed(() => props.status?.statusError || null)
const status = computed(() => props.status?.status || 'idle')

/** 预检查项的中文名称（后端 name 固定为 reachable / tags / modelInstalled / show）。 */
const CHECK_LABELS = Object.freeze({
  reachable: 'Ollama 可连接',
  tags: '模型列表 /api/tags',
  modelInstalled: '当前模型已安装',
  show: '模型信息 /api/show'
})

function checkLabel(name) {
  return CHECK_LABELS[name] || name
}

/** 启动对齐状态的中文说明（后端 syncState：SKIPPED / ALIGNED / FAILED）。 */
function syncLabel(syncState) {
  switch (syncState) {
    case 'ALIGNED':
      return '启动时已对齐运行时模型'
    case 'FAILED':
      return '启动对齐失败'
    case 'SKIPPED':
      return '无需对齐（配置模型即启动默认模型）'
    default:
      return syncState || '—'
  }
}

function formatTime(value) {
  if (!value) return '—'
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleString()
}
</script>

<template>
  <section class="card">
    <header class="card__header">
      <div>
        <h3 class="card__title">智能问答就绪状态</h3>
        <p class="card__desc">
          Q&amp;A READY 只由后端判定：需同时满足可连接、模型列表可读、当前模型存在、
          /api/show 预检查通过（以及配置与运行时一致）。本页不做任何自行推断。
        </p>
      </div>
      <el-tag :type="qaReady ? 'success' : 'danger'" effect="dark" size="large" data-testid="qa-ready-tag">
        {{ view.qaLabel }}
      </el-tag>
    </header>

    <el-alert
      v-if="!qaReady && view.reason"
      class="card__alert"
      type="warning"
      :closable="false"
      show-icon
      title="问答暂不可用的原因"
    >
      <div class="card__alert-body">{{ view.reason }}</div>
    </el-alert>

    <el-alert
      v-if="statusError"
      class="card__alert"
      type="error"
      :closable="false"
      show-icon
      :title="statusError.title"
    >
      <div class="card__alert-body">
        {{ statusError.detail }}
        <span v-if="statusError.code" class="card__muted">（错误码 {{ statusError.code }}）</span>
      </div>
    </el-alert>

    <div v-if="view.recognized" class="checks">
      <h4 class="checks__title">预检查明细</h4>
      <el-empty v-if="checks.length === 0" description="尚无预检查结果" :image-size="60" />
      <ul v-else class="checks__list">
        <li v-for="item in checks" :key="item.name" class="checks__item">
          <el-tag size="small" :type="item.ok ? 'success' : 'danger'" effect="plain">
            {{ item.ok ? '通过' : '未通过' }}
          </el-tag>
          <span class="checks__name">{{ checkLabel(item.name) }}</span>
          <span class="checks__detail text-muted">{{ item.detail }}</span>
        </li>
      </ul>
      <p v-if="view.precheckNote" class="checks__note">{{ view.precheckNote }}</p>
    </div>

    <div v-if="view.recognized" class="consistency">
      <h4 class="checks__title">配置与运行时一致性</h4>
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="配置模型">
          <code class="mono">{{ consistency.configuredModel || '—' }}</code>
        </el-descriptions-item>
        <el-descriptions-item label="运行时模型">
          <code class="mono">{{ consistency.runtimeModel || '—' }}</code>
        </el-descriptions-item>
        <el-descriptions-item label="是否一致">
          <el-tag size="small" :type="consistency.consistent ? 'success' : 'warning'">
            {{ consistency.consistent ? '一致' : '不一致' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="启动对齐">
          {{ syncLabel(consistency.syncState) }}
          <span v-if="consistency.syncError" class="card__muted">（{{ consistency.syncError }}）</span>
        </el-descriptions-item>
        <el-descriptions-item label="切换进行中">
          {{ consistency.switchPending ? '是' : '否' }}
        </el-descriptions-item>
        <el-descriptions-item label="一致性异常">
          <el-tag size="small" :type="consistency.consistencyBroken ? 'danger' : 'success'">
            {{ consistency.consistencyBroken ? '存在（问答已阻断）' : '无' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item v-if="consistency.consistencyError" label="异常说明" :span="2">
          <span class="card__severe">{{ consistency.consistencyError }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="后端采集时间" :span="2">
          {{ formatTime(view.checkedAt) }}
        </el-descriptions-item>
      </el-descriptions>
    </div>

    <p class="footer-hint">
      状态轮询间隔固定 30 秒（页面切到后台时暂停，回到前台立即刷新一次）；当前状态：
      <span class="card__muted">{{ status }}</span>
    </p>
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
  max-width: 720px;
}

.card__alert {
  margin-bottom: 12px;
}

.card__alert-body {
  margin-top: 2px;
  font-size: 13px;
  line-height: 1.7;
}

.card__muted {
  color: #9ca3af;
  font-size: 12px;
}

.card__severe {
  color: #b91c1c;
  font-weight: 600;
}

.checks {
  margin-bottom: 16px;
}

.checks__title {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: #374151;
}

.checks__list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.checks__item {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding: 6px 0;
  border-bottom: 1px dashed #f3f4f6;
  font-size: 13px;
  flex-wrap: wrap;
}

.checks__item:last-child {
  border-bottom: none;
}

.checks__name {
  color: #374151;
  min-width: 160px;
}

.checks__detail {
  flex: 1 1 240px;
  word-break: break-word;
}

.checks__note {
  margin: 8px 0 0;
  font-size: 12px;
  color: #9ca3af;
}

.consistency {
  border-top: 1px solid #f3f4f6;
  padding-top: 16px;
}

.footer-hint {
  margin: 14px 0 0;
  font-size: 12px;
  color: #9ca3af;
}

.mono {
  font-family: 'JetBrains Mono', Consolas, 'Courier New', monospace;
  font-size: 12.5px;
}
</style>
