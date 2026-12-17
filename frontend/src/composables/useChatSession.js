/**
 * 问答会话状态（PHASE 5-C）。
 *
 * 职责：
 * - 管理并**持久化** conversationId（后端没有"会话列表"接口，浏览器是唯一载体）；
 * - 维护本次会话的消息列表；
 * - 发送问答（含"发送中禁止重复提交"与真实等待计时）；
 * - 刷新后从历史接口恢复消息。
 *
 * 三条不可违反的语义：
 * 1. **不做乐观提交**：问答期间只在 `pending` 里显示"发送中的提问"，服务端返回后才把
 *    用户消息与助手回答成对写入 `messages`。这样界面与数据库不会出现单边记录。
 * 2. **多轮 ≠ 上下文连续**：后端不会把历史传给模型（见 PHASE-5C-READONLY-INVENTORY §4.5）。
 *    这里所谓"多轮"只是同一会话内的连续展示、持久化与恢复。
 * 3. **拒答不是错误**：`refused=true` 属于正常业务响应，按普通回答展示。
 */
import { computed, onBeforeUnmount, reactive, ref } from 'vue'

import {
  askQuestion,
  checkSourceConsistency,
  describeChatError,
  getConversationHistory,
  isRefusal,
  QUESTION_MAX_LENGTH
} from '@/api/chat'

const STORAGE_KEY = 'localrag.chat.conversationId.v1'

function readStoredConversationId() {
  try {
    const value = window.localStorage.getItem(STORAGE_KEY)
    return typeof value === 'string' && value.trim() ? value.trim() : null
  } catch {
    return null
  }
}

function writeStoredConversationId(value) {
  try {
    if (value) window.localStorage.setItem(STORAGE_KEY, value)
    else window.localStorage.removeItem(STORAGE_KEY)
  } catch {
    /* localStorage 不可用时静默降级：会话仍可用，只是刷新后需要重新开始 */
  }
}

export function useChatSession() {
  const conversationId = ref(readStoredConversationId())
  /** 已提交的消息（user/assistant 成对来自服务端） */
  const messages = ref([])
  /** 正在发送的提问（尚未落库，界面单独渲染为"发送中"） */
  const pending = reactive({ active: false, question: '', startedAt: 0, elapsed: 0 })
  /** 最近一次失败：{ question, error, refused? } */
  const failure = ref(null)
  const restoring = ref(false)
  const restoreError = ref(null)
  const lastRestoredAt = ref(null)
  /** 最近一次成功响应的诊断信息（hits / model / persisted） */
  const lastMeta = ref(null)

  let elapsedTimer = null

  const hasConversation = computed(() => Boolean(conversationId.value))
  const isEmpty = computed(
    () => messages.value.length === 0 && !pending.active && !failure.value
  )
  const canSend = computed(() => !pending.active)

  function startElapsedTimer() {
    stopElapsedTimer()
    elapsedTimer = setInterval(() => {
      if (!pending.active) return
      pending.elapsed = Math.max(0, Math.floor((Date.now() - pending.startedAt) / 1000))
    }, 500)
  }

  function stopElapsedTimer() {
    if (elapsedTimer) {
      clearInterval(elapsedTimer)
      elapsedTimer = null
    }
  }

  /** 与后端约束保持一致的前端预校验；返回 null 表示通过。 */
  function validateQuestion(raw) {
    const question = String(raw ?? '').trim()
    if (!question) return { ok: false, message: '请输入问题后再发送' }
    if (question.length > QUESTION_MAX_LENGTH) {
      return { ok: false, message: `问题长度不能超过 ${QUESTION_MAX_LENGTH} 个字符` }
    }
    return { ok: true, question }
  }

  /**
   * 发送一个问题。
   *
   * @param {string} raw 原始输入
   * @returns {Promise<{ok: boolean, reason?: string}>}
   */
  async function send(raw) {
    if (pending.active) {
      return { ok: false, reason: 'BUSY' }
    }
    const checked = validateQuestion(raw)
    if (!checked.ok) {
      return { ok: false, reason: checked.message }
    }

    failure.value = null
    pending.active = true
    pending.question = checked.question
    pending.startedAt = Date.now()
    pending.elapsed = 0
    startElapsedTimer()

    try {
      const answer = await askQuestion({
        question: checked.question,
        conversationId: conversationId.value || undefined
      })

      // 服务端返回的 conversationId 是权威值：首次提问时即新生成的会话标识
      if (answer && answer.conversationId) {
        conversationId.value = answer.conversationId
        writeStoredConversationId(answer.conversationId)
      }

      const createdAt = new Date().toISOString()
      messages.value = [
        ...messages.value,
        {
          key: `u-${createdAt}-${messages.value.length}`,
          role: 'user',
          content: checked.question,
          sources: [],
          createdAt
        },
        {
          key: `a-${createdAt}-${messages.value.length}`,
          role: 'assistant',
          content: answer?.answer ?? '',
          sources: Array.isArray(answer?.sources) ? answer.sources : [],
          refused: isRefusal(answer),
          model: answer?.model ?? null,
          persisted: answer?.persisted !== false,
          warning: answer?.warning ?? null,
          createdAt
        }
      ]
      lastMeta.value = {
        model: answer?.model ?? null,
        hits: answer?.retrieval?.hits ?? null,
        persisted: answer?.persisted !== false,
        sourceCount: Array.isArray(answer?.sources) ? answer.sources.length : 0,
        consistent: checkSourceConsistency(answer)
      }
      return { ok: true }
    } catch (error) {
      failure.value = { question: checked.question, error: describeChatError(error) }
      return { ok: false, reason: 'FAILED' }
    } finally {
      pending.active = false
      pending.question = ''
      stopElapsedTimer()
    }
  }

  /** 重新发送上一次失败的提问。 */
  async function retryFailed() {
    if (!failure.value) return { ok: false }
    const question = failure.value.question
    return send(question)
  }

  /** 从服务端恢复当前会话的历史消息（刷新页面后使用）。 */
  async function restore() {
    if (!conversationId.value) {
      messages.value = []
      return { ok: true, restored: 0 }
    }
    restoring.value = true
    restoreError.value = null
    try {
      const history = await getConversationHistory(conversationId.value)
      const list = Array.isArray(history) ? history : []
      messages.value = list.map((item, index) => ({
        key: `h-${item.id ?? index}`,
        id: item.id ?? null,
        role: item.role,
        content: item.content ?? '',
        sources: Array.isArray(item.sources) ? item.sources : [],
        refused: false,
        model: null,
        persisted: true,
        warning: null,
        createdAt: item.createdAt ?? null
      }))
      lastRestoredAt.value = new Date()
      return { ok: true, restored: messages.value.length }
    } catch (error) {
      restoreError.value = describeChatError(error)
      return { ok: false }
    } finally {
      restoring.value = false
    }
  }

  /**
   * 开始一个新会话：清空本地会话标识与消息。
   * **不会删除服务端历史**（后端没有删除接口，旧会话仍可通过其 id 回读）。
   */
  function startNewConversation() {
    conversationId.value = null
    writeStoredConversationId(null)
    messages.value = []
    failure.value = null
    lastMeta.value = null
    lastRestoredAt.value = null
    restoreError.value = null
  }

  onBeforeUnmount(stopElapsedTimer)

  return {
    conversationId,
    messages,
    pending,
    failure,
    restoring,
    restoreError,
    lastRestoredAt,
    lastMeta,
    hasConversation,
    isEmpty,
    canSend,
    send,
    retryFailed,
    restore,
    startNewConversation,
    validateQuestion
  }
}

export { STORAGE_KEY }
export default useChatSession
