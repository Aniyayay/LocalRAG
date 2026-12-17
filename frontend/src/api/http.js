/**
 * 最小 fetch 封装（PHASE 5-A）。
 *
 * 设计原则（后续 5-B/5-C 直接复用，不再重写）：
 * 1. **失败类型严格区分**，不允许混为一谈：
 *    - `network`：请求根本没到服务（后端未启动、端口不通、DNS/连接被拒）；
 *    - `timeout`：请求已发出但在超时时间内没有返回；
 *    - `aborted`：调用方通过 AbortSignal 主动取消；
 *    - `http`：服务端返回了非 2xx 状态码；
 *    - `parse`：响应体不是预期的 JSON（例如代理返回 HTML 错误页）。
 * 2. **保留原始信息**：HTTP 错误一定带上 status、后端 error 码、message 与完整响应体
 *    （含 `upstreamStatus`），不做任何改写或丢弃，便于页面精确提示。
 * 3. **不自动重试**：尤其是 POST /api/chat、POST /api/documents 都不是幂等操作，
 *    重试由调用方显式决定。
 * 4. **超时实现**：内部 AbortController + 定时器；同时支持外部传入 signal（两者取先到）。
 *
 * 后端错误结构（Java 统一出口）：{ "error": "VALIDATION_ERROR", "message": "…" }
 * 其中 `INTERNAL_AI_HTTP_ERROR` 额外带 `"upstreamStatus": 422`。
 */

/** 默认超时（毫秒）；传 0 表示不设超时。 */
export const DEFAULT_TIMEOUT = 15000

/** 失败类型常量。 */
export const ERROR_KIND = Object.freeze({
  NETWORK: 'network',
  TIMEOUT: 'timeout',
  ABORTED: 'aborted',
  HTTP: 'http',
  PARSE: 'parse'
})

/** 统一的请求错误对象。 */
export class ApiError extends Error {
  constructor(message, options = {}) {
    super(message)
    this.name = 'ApiError'
    this.kind = options.kind ?? ERROR_KIND.NETWORK
    /** HTTP 状态码；非 HTTP 错误为 0。 */
    this.status = options.status ?? 0
    /** 后端业务错误码（如 VALIDATION_ERROR / SERVICE_NOT_READY）；非 HTTP 错误为 null。 */
    this.code = options.code ?? null
    /** 上游（Python 内部服务）状态码，仅 INTERNAL_AI_HTTP_ERROR 场景有值。 */
    this.upstreamStatus = options.upstreamStatus ?? null
    /** 原始响应体（对象或文本），便于排查；失败时为 null。 */
    this.data = options.data ?? null
    /** 请求路径，便于日志与提示。 */
    this.path = options.path ?? ''
    /** 底层异常（如 TypeError），便于控制台排查。 */
    this.cause = options.cause ?? null
  }

  get isNetwork() {
    return this.kind === ERROR_KIND.NETWORK
  }

  get isTimeout() {
    return this.kind === ERROR_KIND.TIMEOUT
  }

  get isAborted() {
    return this.kind === ERROR_KIND.ABORTED
  }

  get isHttp() {
    return this.kind === ERROR_KIND.HTTP
  }

  get isParse() {
    return this.kind === ERROR_KIND.PARSE
  }
}

function buildUrl(path, query) {
  if (!query) return path
  const params = new URLSearchParams()
  Object.entries(query).forEach(([key, value]) => {
    if (value === undefined || value === null) return
    params.append(key, String(value))
  })
  const qs = params.toString()
  if (!qs) return path
  return path.includes('?') ? `${path}&${qs}` : `${path}?${qs}`
}

function isJsonResponse(response) {
  const contentType = response.headers.get('content-type') || ''
  return contentType.includes('application/json')
}

/**
 * 把非 JSON 的错误正文压成一行可读文本（例如 Vite 代理返回的 HTML 错误页）。
 * 只用于展示层，原始内容仍完整保存在 ApiError.data 中。
 */
function shortenText(text, max = 200) {
  if (typeof text !== 'string') return null
  const cleaned = text
    .replace(/<[^>]*>/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
  if (!cleaned) return null
  return cleaned.length > max ? `${cleaned.slice(0, max)}…` : cleaned
}

async function readBody(response) {
  const text = await response.text()
  if (!text) return null
  if (isJsonResponse(response)) {
    try {
      return JSON.parse(text)
    } catch {
      return text
    }
  }
  return text
}

/**
 * 执行一次请求。
 *
 * @param {string} path 以 / 开头的同源路径（开发期经 Vite 代理到 Java）
 * @param {object} [options]
 * @param {string} [options.method='GET']
 * @param {object} [options.query] 查询参数
 * @param {any} [options.json] JSON 请求体（自动序列化并设置 Content-Type）
 * @param {FormData} [options.form] 表单请求体（不设置 Content-Type，交给浏览器补 boundary）
 * @param {object} [options.headers]
 * @param {number} [options.timeout=DEFAULT_TIMEOUT] 毫秒，0 表示不超时
 * @param {AbortSignal} [options.signal] 外部取消信号
 * @returns {Promise<any>} 解析后的响应体（JSON 优先，其次文本，空响应为 null）
 */
export async function request(path, options = {}) {
  const {
    method = 'GET',
    query,
    json,
    form,
    headers = {},
    timeout = DEFAULT_TIMEOUT,
    signal
  } = options

  const url = buildUrl(path, query)
  const finalHeaders = { Accept: 'application/json', ...headers }
  let body

  if (form !== undefined && form !== null) {
    body = form
  } else if (json !== undefined && json !== null) {
    body = JSON.stringify(json)
    finalHeaders['Content-Type'] = 'application/json'
  }

  const controller = new AbortController()
  let timedOut = false
  let timer = null
  let onExternalAbort = null

  if (timeout > 0) {
    timer = setTimeout(() => {
      timedOut = true
      controller.abort()
    }, timeout)
  }

  if (signal) {
    if (signal.aborted) {
      if (timer) clearTimeout(timer)
      throw new ApiError('请求已被取消', { kind: ERROR_KIND.ABORTED, path })
    }
    onExternalAbort = () => controller.abort()
    signal.addEventListener('abort', onExternalAbort, { once: true })
  }

  let response
  try {
    response = await fetch(url, {
      method,
      headers: finalHeaders,
      body,
      signal: controller.signal
    })
  } catch (error) {
    if (timedOut) {
      throw new ApiError(`请求超时（${timeout} 毫秒）：${url}`, {
        kind: ERROR_KIND.TIMEOUT,
        path,
        cause: error
      })
    }
    if (error && error.name === 'AbortError') {
      throw new ApiError('请求已被取消', { kind: ERROR_KIND.ABORTED, path, cause: error })
    }
    throw new ApiError(`无法连接后端服务：${url}`, {
      kind: ERROR_KIND.NETWORK,
      path,
      cause: error
    })
  } finally {
    if (timer) clearTimeout(timer)
    if (onExternalAbort && signal) signal.removeEventListener('abort', onExternalAbort)
  }

  if (!response.ok) {
    const data = await readBody(response).catch(() => null)
    const code = data && typeof data === 'object' ? data.error ?? null : null
    const upstreamStatus = data && typeof data === 'object' ? data.upstreamStatus ?? null : null
    const backendMessage =
      data && typeof data === 'object'
        ? data.message ?? null
        : typeof data === 'string'
          ? shortenText(data)
          : null
    throw new ApiError(backendMessage || `请求失败（HTTP ${response.status}）`, {
      kind: ERROR_KIND.HTTP,
      status: response.status,
      code,
      upstreamStatus,
      data,
      path
    })
  }

  if (response.status === 204) return null

  const data = await readBody(response)
  if (isJsonResponse(response) && typeof data === 'string') {
    throw new ApiError(`响应不是合法 JSON：${url}`, {
      kind: ERROR_KIND.PARSE,
      status: response.status,
      data,
      path
    })
  }
  return data
}

export const http = {
  request,
  get: (path, options = {}) => request(path, { ...options, method: 'GET' }),
  post: (path, options = {}) => request(path, { ...options, method: 'POST' }),
  put: (path, options = {}) => request(path, { ...options, method: 'PUT' }),
  del: (path, options = {}) => request(path, { ...options, method: 'DELETE' })
}

export default http
