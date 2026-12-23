/**
 * 问答接口封装（PHASE 5-C）。
 *
 * 只封装后端**已存在**的两条问答接口，不改任何后端契约：
 * - POST /api/chat                                    一次问答
 * - GET  /api/chat/conversations/{conversationId}/messages   会话历史
 *
 * 三个必须遵守的契约事实（见 PHASE-5C-READONLY-INVENTORY.md §3）：
 * 1. **问答必须不设前端超时**（`timeout: 0`）。后端 Python→Ollama 的生成超时是 55 秒、
 *    Java→Python 的读超时是 60 秒；前端若沿用 15 秒默认值，会在后端仍在生成时先判失败，
 *    造成"前端说超时、后端其实成功"的错位。
 *    注意：不设前端超时**不等于**不存在后端超时——55/60 秒两层超时依然生效。
 * 2. **conversationId 必须回用响应返回值**。后端没有"会话列表"接口，会话标识只在响应里
 *    出现；不复用会导致每次提问都新建会话、历史断裂。
 * 3. **来源十个字段全部可空**，缺失保持 `null`（不是 0）；`score` 是 RRF 融合分，
 *    **不是置信度**，不得展示为百分比或"可信度"。
 */
import { ApiError, http } from './http'

export const CHAT_ENDPOINTS = Object.freeze({
  ask: '/api/chat',
  history: (conversationId) =>
    `/api/chat/conversations/${encodeURIComponent(conversationId)}/messages`
})

/** 与后端 ChatRequestValidator 冻结规则一致。 */
export const QUESTION_MAX_LENGTH = 1000

/** 历史查询的超时（毫秒）；问答本身不设超时。 */
export const HISTORY_TIMEOUT = 15000

/**
 * 发起一次问答。
 *
 * @param {object} payload
 * @param {string} payload.question 问题（前端已 trim，长度由后端最终裁决）
 * @param {string} [payload.conversationId] 已有会话标识；省略则由后端新建
 * @param {number} [payload.topK]
 * @param {number} [payload.candidateK]
 * @param {object} [options] 透传给 http 的选项（如 AbortSignal）
 * @returns {Promise<object>} AnswerResult
 */
export function askQuestion(payload = {}, options = {}) {
  const body = { question: payload.question }
  if (payload.conversationId) body.conversationId = payload.conversationId
  if (payload.topK != null) body.topK = payload.topK
  if (payload.candidateK != null) body.candidateK = payload.candidateK
  return http.post(CHAT_ENDPOINTS.ask, { json: body, timeout: 0, ...options })
}

/** 读取某个会话的历史消息（后端按 id 升序、不分页）。 */
export function getConversationHistory(conversationId, options = {}) {
  return http.get(CHAT_ENDPOINTS.history(conversationId), {
    timeout: HISTORY_TIMEOUT,
    ...options
  })
}

/** 拒答判定：只依据后端 `refused` 布尔字段，**不解析答案文本**。 */
export function isRefusal(answer) {
  return Boolean(answer && answer.refused === true)
}

/**
 * 一致性自检：后端保证 retrieval.hits 与 sources.length 同源同数。
 * 返回 true 表示一致（或无法判定时保守返 true）。
 */
export function checkSourceConsistency(answer) {
  if (!answer) return true
  const sources = Array.isArray(answer.sources) ? answer.sources : []
  const hits = answer.retrieval && typeof answer.retrieval.hits === 'number'
    ? answer.retrieval.hits
    : null
  if (hits === null) return true
  return hits === sources.length
}

/**
 * 后端错误码 → 用户可读文案。
 *
 * **一律按 `error` 码分派，不按 HTTP 状态码猜测**；且对"模型故障"一律使用通用措辞，
 * 不虚构精确原因（后端对 Ollama 不可达 / 模型不存在 / 生成超时 / 响应非法四种情况
 * 返回的对外文案完全相同，无法区分 —— 见清单 §5.4）。
 */
const ERROR_CODE_TEXT = Object.freeze({
  VALIDATION_ERROR: {
    title: '提问内容不符合要求',
    detail: '问题不能为空，且长度不能超过 1000 个字符。'
  },
  SERVICE_NOT_READY: {
    title: '服务尚未就绪',
    detail: '后端正在启动恢复或恢复失败，问答暂不可用，请稍后重试。'
  },
  INTERNAL_AI_UNAVAILABLE: {
    title: '内部 AI 服务不可达',
    detail: 'Java 无法连接 Python 内部服务（127.0.0.1:8001），请确认该服务已启动。'
  },
  INTERNAL_AI_CONNECT_TIMEOUT: {
    title: '连接内部 AI 服务超时',
    detail: '与 Python 服务建立连接超时，请确认服务状态与端口占用。'
  },
  INTERNAL_AI_READ_TIMEOUT: {
    title: '问答处理超时',
    detail: '后端等待内部 AI 处理超过 60 秒并已放弃本次请求。请稍后重试；若反复超时，说明生成确实过慢。'
  },
  INTERNAL_AI_INVALID_RESPONSE: {
    title: '内部 AI 服务响应异常',
    detail: 'Python 返回的数据结构不符合约定，请联系维护方检查日志。'
  },
  INTERNAL_AI_HTTP_ERROR: {
    title: '模型生成失败',
    detail: '模型侧没有返回可用结果。若这是本次启动后的第一次提问，本地模型可能仍在加载（冷启动约 1 分钟），请稍后重试一次。'
  },
  DATABASE_ERROR: {
    title: '数据库操作失败',
    detail: '服务端读写问答记录时出错，请稍后重试。'
  }
})

/** 上游状态码细化：Python 侧的 503/422 语义与 502 不同。 */
const UPSTREAM_TEXT = Object.freeze({
  503: {
    title: '检索服务未就绪',
    detail: '内部 AI 服务的向量化或索引尚未就绪（Python 返回 503），请稍后重试。'
  },
  422: {
    title: '问题超出模型可处理长度',
    detail: '问题过长导致无法处理（Python 返回 422），请缩短问题后重试。'
  }
})

/**
 * 把任意错误归一成 { code, title, detail, retriable }，供页面直接展示。
 *
 * @param {unknown} error 通常为 ApiError
 * @returns {{ code: string|null, title: string, detail: string, retriable: boolean, raw: unknown }}
 */
export function describeChatError(error) {
  if (!(error instanceof ApiError)) {
    return {
      code: null,
      title: '操作失败',
      detail: error?.message || '发生未知错误，请查看浏览器控制台。',
      retriable: true,
      raw: error
    }
  }

  if (error.isNetwork) {
    return {
      code: 'NETWORK',
      title: '无法连接后端服务',
      detail: '请求没有到达 Java 后端，请确认服务已启动且端口可访问。',
      retriable: true,
      raw: error
    }
  }
  if (error.isAborted) {
    return {
      code: 'ABORTED',
      title: '请求已被取消',
      detail: '本次提问被主动中断，结果未知，请刷新历史确认。',
      retriable: true,
      raw: error
    }
  }
  if (error.isParse) {
    return {
      code: 'PARSE',
      title: '响应格式异常',
      detail: '后端返回的不是合法 JSON，可能命中了非本项目服务或代理错误页。',
      retriable: true,
      raw: error
    }
  }
  // 问答请求不设前端超时；若仍出现 timeout，说明调用方显式设置了超时
  if (error.isTimeout) {
    return {
      code: 'TIMEOUT',
      title: '客户端请求超时',
      detail: '前端设置的超时时间已到。若后端仍在生成，请刷新历史确认是否已产生记录。',
      retriable: true,
      raw: error
    }
  }

  // 非 JSON 的 HTTP 错误：代理层产物（后端未启动/不可达）
  if (!error.code && (error.data == null || typeof error.data === 'string')) {
    return {
      code: 'PROXY_ERROR',
      title: '无法连接后端服务',
      detail: `代理返回了 HTTP ${error.status} 且没有业务错误体，说明请求未到达 Java 后端。请确认后端已启动后重试。`,
      retriable: true,
      raw: error
    }
  }

  // 上游状态码细化优先于通用码（Python 503/422 与"模型生成失败"语义不同）
  const upstream = error.upstreamStatus
  if (error.code === 'INTERNAL_AI_HTTP_ERROR' && upstream && UPSTREAM_TEXT[upstream]) {
    const known = UPSTREAM_TEXT[upstream]
    return {
      code: error.code,
      title: known.title,
      detail: `${known.detail}（上游状态码 ${upstream}）`,
      retriable: true,
      raw: error
    }
  }

  const known = error.code ? ERROR_CODE_TEXT[error.code] : null
  const parts = []
  if (known) parts.push(known.detail)
  if (error.upstreamStatus != null) parts.push(`上游状态码 ${error.upstreamStatus}`)
  if (error.code) parts.push(`错误码 ${error.code}`)

  return {
    code: error.code ?? null,
    title: known ? known.title : `请求失败（HTTP ${error.status}）`,
    detail: parts.filter(Boolean).join('；'),
    retriable: true,
    raw: error
  }
}

export { ApiError }
export default {
  CHAT_ENDPOINTS,
  QUESTION_MAX_LENGTH,
  HISTORY_TIMEOUT,
  askQuestion,
  getConversationHistory,
  isRefusal,
  checkSourceConsistency,
  describeChatError
}
