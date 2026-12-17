<script setup>
/**
 * 智能问答页（PHASE 5-C）。
 *
 * 把 Java 后端**已有**的问答接口接到浏览器上，全部数据来自真实后端：
 *   POST /api/chat                                    一次问答
 *   GET  /api/chat/conversations/{id}/messages        会话历史
 *
 * 设计约束（对应 PHASE-5C-ACCEPTANCE-CRITERIA.md）：
 * 1. **不做乐观提交**：问答期间只显示"发送中的提问"，服务端返回后才成对追加消息；
 * 2. **问答请求不设前端超时**（`api/chat.js` 内 `timeout: 0`）。注意这不代表没有后端超时
 *    —— Java→Python 60 秒、Python→Ollama 55 秒两层超时依然生效；
 * 3. **conversationId 持久化到 localStorage** 并在后续提问中回用，刷新后据此恢复历史；
 * 4. **等待反馈如实显示已等待秒数**，不伪造生成进度百分比；
 * 5. **本阶段的"多轮"仅指同会话内的连续展示与留存**，后端不会把历史传给模型，
 *    界面与文案均不得暗示"模型记得上一轮"。
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'

import { QUESTION_MAX_LENGTH } from '@/api/chat'
import ChatMessageItem from '@/components/chat/ChatMessageItem.vue'
import { useChatSession } from '@/composables/useChatSession'
import { useReadiness } from '@/composables/useReadiness'

const { state: readiness } = useReadiness()
const {
  conversationId,
  messages,
  pending,
  failure,
  restoring,
  restoreError,
  lastRestoredAt,
  lastMeta,
  isEmpty,
  canSend,
  send,
  retryFailed,
  restore,
  startNewConversation
} = useChatSession()

const draft = ref('')
const listRef = ref(null)

const trimmedLength = computed(() => draft.value.trim().length)
const overLimit = computed(() => trimmedLength.value > QUESTION_MAX_LENGTH)
const readyToAsk = computed(() => Boolean(readiness.ready))
const sendDisabled = computed(
  () => !readyToAsk.value || !canSend.value || trimmedLength.value === 0 || overLimit.value
)
/** 冷启动提示阈值：超过该秒数后追加"首次提问较慢"的说明 */
const SLOW_HINT_SECONDS = 20
const showSlowHint = computed(() => pending.active && pending.elapsed >= SLOW_HINT_SECONDS)
const shortConversationId = computed(() =>
  conversationId.value ? `${conversationId.value.slice(0, 8)}…` : '未开始'
)

function scrollToBottom() {
  nextTick(() => {
    const el = listRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

watch(() => messages.value.length, scrollToBottom)
watch(() => pending.active, scrollToBottom)

async function submit() {
  if (pending.active) return
  if (!readyToAsk.value) {
    ElMessage.warning('服务尚未就绪，暂时无法提问')
    return
  }
  if (overLimit.value) {
    ElMessage.warning(`问题长度不能超过 ${QUESTION_MAX_LENGTH} 个字符`)
    return
  }
  const result = await send(draft.value)
  if (result.ok) {
    draft.value = ''
  } else if (result.reason && result.reason !== 'FAILED' && result.reason !== 'BUSY') {
    ElMessage.warning(result.reason)
  }
}

async function retry() {
  if (pending.active) return
  await retryFailed()
}

function newConversation() {
  startNewConversation()
  draft.value = ''
  ElMessage.success('已开始新会话（旧会话的历史仍保留在服务端）')
}

async function refreshHistory() {
  const result = await restore()
  if (result.ok) ElMessage.success(`已刷新历史：${result.restored} 条消息`)
}

onMounted(async () => {
  if (conversationId.value) {
    await restore()
  }
  scrollToBottom()
})
</script>

<template>
  <section class="page-card">
    <header class="page-card__header">
      <div>
        <h2 class="page-card__title">智能问答</h2>
        <p class="page-card__desc">
          基于知识库内容回答问题，并在回答中给出可追溯的来源。
          <span class="page-card__note">每次提问独立检索；系统不会把历史消息作为模型上下文。</span>
        </p>
      </div>
      <div class="page-card__meta">
        <el-tag size="small" type="info" effect="plain">会话 {{ shortConversationId }}</el-tag>
        <el-tag v-if="lastMeta?.model" size="small" effect="plain">{{ lastMeta.model }}</el-tag>
      </div>
    </header>

    <div class="toolbar">
      <div class="toolbar__actions">
        <el-button size="small" :loading="restoring" :disabled="!conversationId" @click="refreshHistory">
          刷新历史
        </el-button>
        <el-button size="small" :disabled="pending.active" @click="newConversation">
          开始新会话
        </el-button>
      </div>
      <div class="toolbar__hint">
        <span v-if="!readyToAsk" class="toolbar__hint-warn">服务未就绪，提问暂不可用</span>
        <span v-else-if="lastRestoredAt">历史恢复于 {{ lastRestoredAt.toLocaleTimeString() }}</span>
        <span v-else>输入问题后按 Enter 发送，Shift + Enter 换行</span>
      </div>
    </div>

    <el-alert
      v-if="restoreError"
      class="state-alert"
      type="error"
      :closable="false"
      show-icon
      :title="restoreError.title"
    >
      <div class="state-alert__body">{{ restoreError.detail }}</div>
    </el-alert>

    <div ref="listRef" class="chat-list">
      <el-empty
        v-if="isEmpty && !restoring"
        description="还没有对话。输入问题开始第一次提问；连续提问会记录在同一会话中。"
      />
      <div v-else-if="restoring && messages.length === 0" class="chat-loading">
        正在恢复历史消息…
      </div>

      <ChatMessageItem
        v-for="message in messages"
        :key="message.key"
        :message="message"
      />

      <ChatMessageItem
        v-if="pending.active"
        :message="{ role: 'user', content: pending.question }"
        variant="pending"
      />

      <template v-if="failure">
        <ChatMessageItem
          :message="{ role: 'user', content: failure.question }"
          variant="failed"
        />
        <el-alert
          class="state-alert"
          type="error"
          :closable="false"
          show-icon
          :title="failure.error.title"
        >
          <div class="state-alert__body">
            {{ failure.error.detail }}
            <span v-if="failure.error.code" class="text-muted">（错误码 {{ failure.error.code }}）</span>
          </div>
          <div class="state-alert__actions">
            <el-button size="small" :loading="pending.active" @click="retry">重新发送</el-button>
          </div>
        </el-alert>
      </template>

      <el-alert
        v-if="pending.active"
        class="state-alert"
        type="info"
        :closable="false"
        show-icon
        :title="`正在思考…已等待 ${pending.elapsed} 秒`"
      >
        <div class="state-alert__body">
          问答由服务端同步完成（检索 + 生成），完成前请勿重复提交。
          <span class="text-muted">（不提供生成进度百分比）</span>
          <template v-if="showSlowHint">
            <br />
            等待时间较长：若这是本次启动后的第一次提问，本地模型可能正在加载（冷启动约 1 分钟）。
          </template>
        </div>
      </el-alert>

      <p v-if="lastMeta" class="chat-meta">
        本次检索命中 {{ lastMeta.hits ?? '—' }} 条 / 来源 {{ lastMeta.sourceCount }} 条
        <span v-if="lastMeta.consistent" class="text-muted">（一致）</span>
        <span v-else class="chat-meta__warn">（数量不一致，请反馈）</span>
        <span v-if="lastMeta.persisted === false" class="chat-meta__warn">· 历史未保存</span>
      </p>
    </div>

    <div class="composer">
      <el-input
        v-model="draft"
        type="textarea"
        :rows="3"
        resize="none"
        maxlength="1200"
        placeholder="输入你的问题…（Enter 发送 / Shift + Enter 换行）"
        :disabled="pending.active"
        @keydown.enter.exact.prevent="submit"
      />
      <div class="composer__bar">
        <span class="composer__count" :class="{ 'composer__count--over': overLimit }">
          {{ trimmedLength }} / {{ QUESTION_MAX_LENGTH }}
        </span>
        <el-button
          type="primary"
          :loading="pending.active"
          :disabled="sendDisabled"
          @click="submit"
        >
          {{ pending.active ? '思考中…' : '发送' }}
        </el-button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.page-card {
  background: #ffffff;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  padding: 24px;
  display: flex;
  flex-direction: column;
  min-height: calc(100vh - 260px);
}

.page-card__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.page-card__title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  color: #111827;
}

.page-card__desc {
  margin: 6px 0 0;
  font-size: 13px;
  color: #6b7280;
}

.page-card__note {
  color: #9ca3af;
}

.page-card__meta {
  display: inline-flex;
  gap: 8px;
  align-items: center;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 0 14px;
  border-top: 1px solid #f3f4f6;
}

.toolbar__actions {
  display: inline-flex;
  gap: 8px;
}

.toolbar__hint {
  font-size: 12px;
  color: #9ca3af;
}

.toolbar__hint-warn {
  color: #d97706;
}

.state-alert {
  margin-bottom: 12px;
}

.state-alert__body {
  margin-top: 2px;
  font-size: 13px;
  line-height: 1.6;
}

.state-alert__actions {
  margin-top: 8px;
}

.chat-list {
  flex: 1;
  min-height: 220px;
  max-height: calc(100vh - 520px);
  overflow-y: auto;
  padding: 8px 4px 8px 0;
}

.chat-loading {
  padding: 40px 0;
  text-align: center;
  font-size: 13px;
  color: #9ca3af;
}

.chat-meta {
  margin: 6px 0 0;
  font-size: 12px;
  color: #9ca3af;
}

.chat-meta__warn {
  color: #d97706;
}

.composer {
  border-top: 1px solid #f3f4f6;
  padding-top: 12px;
}

.composer__bar {
  margin-top: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.composer__count {
  font-size: 12px;
  color: #9ca3af;
}

.composer__count--over {
  color: #dc2626;
  font-weight: 600;
}
</style>
