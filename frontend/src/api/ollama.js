/**
 * Ollama 配置与状态接口封装（PHASE 6-D-3）。
 *
 * 只封装 Java 后端**已存在**的两个接口（PHASE 6-D-2 实现并验收），不新增、不改造后端契约：
 * - `GET  /api/ollama/status`  聚合状态（恒 200，故障通过字段表达）
 * - `PUT  /api/ollama/model`   切换模型（先切运行时再原子持久化，失败按需回滚）
 *
 * 约定：
 * 1. 两个接口的字段名都是 **camelCase**（与 `/api/index/status` 的 snake_case 不同），
 *    这里不做归一化转换，直接把后端响应交给上层展示——避免"前端再造一套字段"。
 * 2. `PUT /api/ollama/model` 会触发 Python 侧的 `/api/tags` 与 `/api/show` 校验，
 *    最坏耗时可达 10 秒以上，因此**单独放宽前端超时到 60 秒**（与 Java 侧读超时一致），
 *    避免前端先断开而让后端仍在执行。
 * 3. 不自动重试：模型切换不是幂等操作，重试由页面显式触发。
 * 4. 本模块**不**推断 Q&A READY，也不根据 `/api/tags` 成功去猜测可用性——
 *    最终判断只认后端返回的 `qa.ready`。
 */
import { ApiError, http } from './http.js'

/** 后端接口路径（与 Java `OllamaController` 一致）。 */
export const OLLAMA_ENDPOINTS = Object.freeze({
  status: '/api/ollama/status',
  model: '/api/ollama/model'
})

/** 状态查询超时（毫秒）。 */
export const STATUS_TIMEOUT = 15000

/** 模型切换超时（毫秒）：需要覆盖 Python 侧的 tags + show 校验耗时。 */
export const SWITCH_TIMEOUT = 60000

/**
 * 查询 Ollama 聚合状态。
 *
 * @param {object} [options] 透传给 http 的选项
 * @returns {Promise<object>} 后端 `OllamaStatusSnapshot`
 */
export function getOllamaStatus(options = {}) {
  return http.get(OLLAMA_ENDPOINTS.status, { timeout: STATUS_TIMEOUT, ...options })
}

/**
 * 提交模型切换。
 *
 * @param {string} model 目标模型名（必须来自已安装列表，本模块不做任何下载/拉取）
 * @param {object} [options] 透传给 http 的选项
 * @returns {Promise<object>} 后端 `ModelSwitchResult`（含一致性证据）
 */
export function putOllamaModel(model, options = {}) {
  return http.put(OLLAMA_ENDPOINTS.model, {
    json: { model },
    timeout: SWITCH_TIMEOUT,
    ...options
  })
}

/**
 * 模型切换失败的统一文案表（错误码来自 `OllamaExceptionHandler`）。
 *
 * `severe=true` 表示"运行时与持久化已无法自动恢复一致"，页面必须显著提示，
 * 且不得显示为普通失败后仍然就绪。
 */
export const OLLAMA_ERROR_TEXT = Object.freeze({
  VALIDATION_ERROR: {
    title: '模型名不合法',
    detail: '请求的模型名为空、含空白字符或过长，未提交切换。',
    severe: false
  },
  SWITCH_BUSY: {
    title: '已有切换正在进行',
    detail: '另一个模型切换尚未结束（或内部服务拒绝切换），请稍后重试。',
    severe: false
  },
  MODEL_NOT_INSTALLED: {
    title: '模型未安装',
    detail: '目标模型不在 Ollama 已安装列表中。本应用不会自动下载模型。',
    severe: false
  },
  OLLAMA_UNAVAILABLE: {
    title: 'Ollama 当前不可用',
    detail: '无法连接 Ollama 或配置非法，运行时模型未被改动。',
    severe: false
  },
  CONFIG_PERSIST_FAILED: {
    title: '配置持久化失败（已回滚）',
    detail: '写入配置文件失败，已把运行时与配置回滚到原模型，当前状态仍一致。',
    severe: false
  },
  CONSISTENCY_BROKEN: {
    title: '运行时与配置无法恢复一致',
    detail: '切换失败且回滚也失败，问答已被判定为不可用。请检查 Ollama 与配置文件后重试。',
    severe: true
  }
})

/**
 * 把任意错误归一成页面可直接展示的结构（与 `describeChatError` 风格一致）。
 *
 * @param {unknown} error 通常是 `ApiError`
 * @returns {{code: string|null, title: string, detail: string, retriable: boolean, severe: boolean, raw: unknown}}
 */
export function describeOllamaError(error) {
  if (!(error instanceof ApiError)) {
    return {
      code: null,
      title: '操作失败',
      detail: error?.message || '发生未知错误，请查看浏览器控制台。',
      retriable: true,
      severe: false,
      raw: error
    }
  }

  const code = error.code ?? null

  if (error.isNetwork) {
    return {
      code: 'NETWORK',
      title: '无法连接后端服务',
      detail: '请确认 Java 后端已启动（默认 127.0.0.1:8080）。',
      retriable: true,
      severe: false,
      raw: error
    }
  }
  if (error.isTimeout) {
    return {
      code: 'TIMEOUT',
      title: '请求超时',
      detail: '后端在超时时间内没有返回结果，请稍后重试或减少并发操作。',
      retriable: true,
      severe: false,
      raw: error
    }
  }
  if (error.isAborted) {
    return {
      code: 'ABORTED',
      title: '请求已取消',
      detail: '操作被取消。',
      retriable: true,
      severe: false,
      raw: error
    }
  }
  if (error.isParse) {
    return {
      code: 'PARSE',
      title: '响应格式异常',
      detail: '后端返回的内容不是合法 JSON，请检查代理或后端日志。',
      retriable: true,
      severe: false,
      raw: error
    }
  }

  const known = code ? OLLAMA_ERROR_TEXT[code] : null
  if (known) {
    const backendMessage = error.message && error.message !== `请求失败（HTTP ${error.status}）`
    return {
      code,
      title: known.title,
      // 后端 message 是更具体的说明，优先展示；没有时退回通用文案
      detail: backendMessage ? `${known.detail}（后端信息：${error.message}）` : known.detail,
      retriable: !known.severe,
      severe: known.severe,
      raw: error
    }
  }

  if (error.isHttp) {
    const parts = [`后端返回 HTTP ${error.status}`]
    if (code) parts.push(`错误码 ${code}`)
    return {
      code,
      title: '服务器返回错误',
      detail: `${parts.join('，')}：${error.message}`,
      retriable: true,
      severe: false,
      raw: error
    }
  }

  return {
    code,
    title: '操作失败',
    detail: error.message || '发生未知错误。',
    retriable: true,
    severe: false,
    raw: error
  }
}

export { http }
