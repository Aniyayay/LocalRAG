<script setup>
/**
 * 单条问答消息（PHASE 5-C）。
 *
 * 只负责展示，不发请求、不改数据。
 *
 * 三个必须遵守的展示约束：
 * 1. **来源字段全部可空**：缺失显示 "—"，不得显示成 0（`pageNumber: null` 不等于第 0 页）。
 * 2. **`score` 是 RRF 融合分，不是置信度**：只作诊断信息展示，不出现百分比、"可信度"等措辞。
 * 3. **`refused=true` 是正常业务响应**（检索无据的程序级拒答），按普通回答展示，
 *    不给"失败/错误"样式；`persisted=false` 才需要显式降级提示。
 */
import { computed } from 'vue'

const props = defineProps({
  message: { type: Object, required: true },
  /** 'sent' | 'pending' | 'failed' */
  variant: { type: String, default: 'sent' }
})

const isUser = computed(() => props.message.role === 'user')
const sources = computed(() => (Array.isArray(props.message.sources) ? props.message.sources : []))
const hasSources = computed(() => sources.value.length > 0)
const isRefused = computed(() => props.message.refused === true)
const notPersisted = computed(() => props.message.persisted === false)

function show(value) {
  if (value === null || value === undefined || value === '') return '—'
  return String(value)
}

function pageText(source) {
  return source.pageNumber == null ? '页 —' : `页 ${source.pageNumber}`
}

function chunkText(source) {
  return source.chunkIndex == null ? '片段 —' : `片段 #${source.chunkIndex}`
}

function scoreText(source) {
  const score = source.score
  if (typeof score !== 'number' || !Number.isFinite(score)) return '—'
  return score.toFixed(4)
}

function offsetText(source) {
  if (source.startOffset == null || source.endOffset == null) return '—'
  return `${source.startOffset}–${source.endOffset}`
}
</script>

<template>
  <article class="msg" :class="[`msg--${isUser ? 'user' : 'assistant'}`, `msg--${variant}`]">
    <div class="msg__meta">
      <span class="msg__role">{{ isUser ? '我' : '助手' }}</span>
      <span v-if="message.model" class="msg__model">{{ message.model }}</span>
      <span v-if="isRefused" class="msg__badge msg__badge--refused">未检索到相关资料</span>
      <span v-if="variant === 'pending'" class="msg__badge msg__badge--pending">发送中…</span>
      <span v-if="variant === 'failed'" class="msg__badge msg__badge--failed">发送失败</span>
    </div>

    <div class="msg__bubble">
      <p class="msg__content">{{ message.content }}</p>
    </div>

    <el-alert
      v-if="notPersisted"
      class="msg__alert"
      type="warning"
      :closable="false"
      show-icon
      title="回答已生成，但消息历史未保存"
    >
      {{ message.warning || '本次回答没有被写入历史记录，刷新页面后将无法恢复。' }}
    </el-alert>

    <section v-if="hasSources" class="sources">
      <header class="sources__header">
        引用来源（{{ sources.length }} 条）
        <span class="sources__hint">按上下文顺序；融合分仅用于诊断，不代表答案置信度</span>
      </header>
      <ol class="sources__list">
        <li v-for="(source, index) in sources" :key="source.chunkId || index" class="source">
          <div class="source__head">
            <span class="source__index">[{{ index + 1 }}]</span>
            <span class="source__file">{{ show(source.sourceFile) }}</span>
            <el-tag size="small" type="info" effect="plain">{{ show(source.sourceType) }}</el-tag>
            <span class="source__pos">{{ pageText(source) }} · {{ chunkText(source) }}</span>
          </div>
          <p class="source__snippet">{{ show(source.snippet) }}</p>
          <div class="source__foot">
            <span>chunk_id <code>{{ show(source.chunkId) }}</code></span>
            <span>document_id <code>{{ show(source.documentId) }}</code></span>
            <span>偏移 {{ offsetText(source) }}</span>
            <span>融合分 {{ scoreText(source) }}</span>
          </div>
        </li>
      </ol>
    </section>
  </article>
</template>

<style scoped>
.msg {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 20px;
}

.msg--user {
  align-items: flex-end;
}

.msg--assistant {
  align-items: flex-start;
}

.msg__meta {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: #6b7280;
}

.msg__role {
  font-weight: 600;
  color: #374151;
}

.msg__model {
  color: #9ca3af;
}

.msg__badge {
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 11px;
  line-height: 18px;
}

.msg__badge--refused {
  background: #f3f4f6;
  color: #4b5563;
}

.msg__badge--pending {
  background: #eff6ff;
  color: #1f6feb;
}

.msg__badge--failed {
  background: #fef2f2;
  color: #dc2626;
}

.msg__bubble {
  max-width: 760px;
  padding: 12px 14px;
  border-radius: 12px;
  background: #ffffff;
  border: 1px solid #e5e7eb;
}

.msg--user .msg__bubble {
  background: #eff6ff;
  border-color: #dbeafe;
}

.msg--failed .msg__bubble {
  border-color: #fecaca;
  background: #fff7f7;
}

.msg__content {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.7;
  color: #111827;
}

.msg__alert {
  max-width: 760px;
}

.sources {
  max-width: 760px;
  width: 100%;
}

.sources__header {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  font-size: 12px;
  font-weight: 600;
  color: #374151;
  margin-bottom: 6px;
}

.sources__hint {
  font-weight: 400;
  color: #9ca3af;
}

.sources__list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.source {
  border: 1px solid #eef0f3;
  border-radius: 10px;
  padding: 10px 12px;
  background: #fafbfc;
}

.source__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: #4b5563;
}

.source__index {
  font-weight: 600;
  color: #1f6feb;
}

.source__file {
  font-weight: 600;
  color: #111827;
}

.source__pos {
  color: #9ca3af;
}

.source__snippet {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.65;
  color: #4b5563;
  white-space: pre-wrap;
  word-break: break-word;
}

.source__foot {
  margin-top: 6px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  font-size: 11px;
  color: #9ca3af;
}

.source__foot code {
  font-size: 11px;
  color: #6b7280;
}
</style>
