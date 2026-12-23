/**
 * 文档管理接口封装（PHASE 5-B-1）。
 *
 * 只封装后端**已存在**的四个文档接口，不改任何后端契约：
 * - GET    /api/documents            文档列表（裸数组，created_at DESC）
 * - POST   /api/documents            上传（multipart，字段名 file）→ **201**
 * - GET    /api/documents/{id}       文档详情（含 indexSynced / indexWarning）
 * - DELETE /api/documents/{id}       删除 → 200 { deleted, fileDeleted, message }
 *
 * 三个必须注意的契约事实（详见 PHASE-5-B1-READONLY-INVENTORY.md §6）：
 * 1. **上传成功是 201 而非 200** —— 一律用 `response.ok` 语义（http.js 已处理），
 *    本模块不硬编码状态码判断。
 * 2. **上传没有合理的前端超时** —— Java 侧调用 Python 的读超时是 60 秒，前端默认
 *    15 秒会让"后端实际已成功"的上传被误报为超时。因此上传请求固定 `timeout: 0`
 *    （不设超时），由用户主动放弃或后端返回来决定结束。
 * 3. **删除可能 200 但 fileDeleted=false** —— 调用方必须读 `fileDeleted` 与
 *    `message`，不能只看状态码就提示"删除成功"。
 */
import { ApiError, http } from './http'

export const DOCUMENT_ENDPOINTS = Object.freeze({
  list: '/api/documents',
  create: '/api/documents',
  detail: (documentId) => `/api/documents/${encodeURIComponent(documentId)}`,
  remove: (documentId) => `/api/documents/${encodeURIComponent(documentId)}`
})

/** 与后端 DocumentStatus 常量一一对应；ACTIVE 为历史遗留取值，按就绪处理。 */
export const DOCUMENT_STATUS = Object.freeze({
  PENDING: 'PENDING',
  READY: 'READY',
  ACTIVE: 'ACTIVE',
  FAILED: 'FAILED',
  DELETING: 'DELETING'
})

/** 单文件大小上限（与 Java `localrag.documents.max-file-size-bytes` 一致）。 */
export const MAX_UPLOAD_BYTES = 52428800

/** 允许的扩展名（与 Java `DocumentService.ALLOWED_EXTENSIONS` 一致，小写比较）。 */
export const ALLOWED_EXTENSIONS = Object.freeze(['pdf', 'docx', 'txt'])

/** 列表/详情/删除的超时（毫秒）；上传不适用（见文件头说明）。 */
export const LIST_TIMEOUT = 15000
export const DELETE_TIMEOUT = 30000

function extractExtension(fileName) {
  const name = String(fileName ?? '')
  const dot = name.lastIndexOf('.')
  return dot < 0 ? '' : name.slice(dot + 1).toLowerCase()
}

/**
 * 上传前的本地预校验：只做"能立刻判定一定失败"的检查，减少无效请求。
 * 返回 null 表示通过，否则返回中文错误描述。
 */
export function validateFileBeforeUpload(file) {
  if (!file) return '请选择要上传的文件'
  if (!file.size) return `文件内容为空：${file.name}`
  if (file.size > MAX_UPLOAD_BYTES) {
    return `文件超过大小限制（最大 ${Math.floor(MAX_UPLOAD_BYTES / 1024 / 1024)} MB）：${file.name}`
  }
  const ext = extractExtension(file.name)
  if (!ext) return `文件缺少扩展名，仅支持 ${ALLOWED_EXTENSIONS.join(' / ')}`
  if (!ALLOWED_EXTENSIONS.includes(ext)) {
    return `不支持的文档格式（.${ext}），仅支持 ${ALLOWED_EXTENSIONS.join(' / ')}`
  }
  return null
}

/** 文档列表。 */
export function listDocuments(options = {}) {
  return http.get(DOCUMENT_ENDPOINTS.list, { timeout: LIST_TIMEOUT, ...options })
}

/**
 * 上传单个文档。
 *
 * `timeout: 0` 是刻意设置：真实文档的解析 + 向量化 + 索引构建可能远超前端默认超时，
 * 提前中断只会造成"页面报失败、后端其实已成功"的错位。
 */
export function uploadDocument(file, options = {}) {
  const form = new FormData()
  form.append('file', file)
  return http.post(DOCUMENT_ENDPOINTS.create, { form, timeout: 0, ...options })
}

/** 文档详情（含索引同步状态）。 */
export function getDocument(documentId, options = {}) {
  return http.get(DOCUMENT_ENDPOINTS.detail(documentId), { timeout: LIST_TIMEOUT, ...options })
}

/** 删除文档。 */
export function deleteDocument(documentId, options = {}) {
  return http.del(DOCUMENT_ENDPOINTS.remove(documentId), { timeout: DELETE_TIMEOUT, ...options })
}

/**
 * 后端业务错误码 → 用户可读文案。
 *
 * 一律按 `error` 码分派，**不按 HTTP 状态码猜测**：例如 PROCESSING_FAILED 是 422，
 * 若按状态码翻译会误解成"请求格式错误"，而它实际表示"文档解析/切片失败"。
 */
const ERROR_CODE_TEXT = Object.freeze({
  VALIDATION_ERROR: {
    title: '请求未被接受',
    detail: '文件为空、格式不受支持或参数不合法。'
  },
  NOT_FOUND: {
    title: '文档不存在',
    detail: '该文档可能已被删除，请刷新列表确认。'
  },
  CONFLICT: {
    title: '文档正在处理中',
    detail: '请等待处理结束（状态变为就绪或失败）后再执行此操作。'
  },
  PAYLOAD_TOO_LARGE: {
    title: '文件超过大小限制',
    detail: '单文件上限为 50 MB，请压缩或拆分后重试。'
  },
  PROCESSING_FAILED: {
    title: '文档处理失败',
    detail: '文档解析、切片或数据校验未通过，该文件可能已损坏或不含可提取文本。'
  },
  FILE_STORAGE_ERROR: {
    title: '文件存储失败',
    detail: '服务端写入文档文件时出错，请检查磁盘空间与目录权限。'
  },
  DATABASE_ERROR: {
    title: '数据库操作失败',
    detail: '服务端写入业务数据时出错，请稍后重试并检查后端日志。'
  },
  SERVICE_NOT_READY: {
    title: '服务尚未就绪',
    detail: '后端正在启动恢复或恢复失败，业务接口暂不可用，请稍后重试。'
  },
  INTERNAL_AI_UNAVAILABLE: {
    title: '内部 AI 服务不可用',
    detail: 'Java 无法连接 Python 内部服务（127.0.0.1:8001），请确认该服务已启动。'
  },
  INTERNAL_AI_CONNECT_TIMEOUT: {
    title: '连接内部 AI 服务超时',
    detail: '与 Python 服务建立连接超时，请确认服务状态与端口占用。'
  },
  INTERNAL_AI_READ_TIMEOUT: {
    title: '内部 AI 服务处理超时',
    detail: '后端等待 Python 处理超过 60 秒。文档可能已被标记为失败，请刷新列表确认实际状态。'
  },
  INTERNAL_AI_HTTP_ERROR: {
    title: '内部 AI 服务返回错误',
    detail: 'Python 服务返回了非成功的业务结果，详见上游状态码与消息。'
  },
  INTERNAL_AI_INVALID_RESPONSE: {
    title: '内部 AI 服务响应异常',
    detail: 'Python 返回的数据结构不符合约定，请联系维护方检查日志。'
  }
})

/**
 * 把任意错误归一成 { code, title, detail }，供页面直接展示。
 *
 * @param {unknown} error 通常为 ApiError
 * @param {object} [extra] 可选的补充上下文（如 { fileName }）
 * @returns {{ code: string|null, title: string, detail: string, raw: unknown }}
 */
export function describeDocumentError(error, extra = {}) {
  const fileName = extra.fileName ? `（${extra.fileName}）` : ''

  if (!(error instanceof ApiError)) {
    return {
      code: null,
      title: '操作失败',
      detail: error?.message || '发生未知错误，请查看浏览器控制台。',
      raw: error
    }
  }

  if (error.isNetwork) {
    return {
      code: 'NETWORK',
      title: '无法连接后端服务',
      detail: '请求没有到达 Java 后端，请确认服务已启动且端口可访问。',
      raw: error
    }
  }
  if (error.isTimeout) {
    return {
      code: 'TIMEOUT',
      title: '请求超时',
      detail: '在超时时间内未收到后端响应。若为上传操作，后端可能仍在处理，请刷新列表确认。',
      raw: error
    }
  }
  if (error.isAborted) {
    return {
      code: 'ABORTED',
      title: '请求已被取消',
      detail: '操作被主动中断，结果未知，请刷新列表确认当前状态。',
      raw: error
    }
  }
  if (error.isParse) {
    return {
      code: 'PARSE',
      title: '响应格式异常',
      detail: '后端返回的不是合法 JSON，可能命中了非本项目服务或代理错误页。',
      raw: error
    }
  }

  // 非 JSON 的 HTTP 错误基本只可能来自代理/连接层：例如 Vite dev 代理在后端不可达时
  // 返回「HTTP 500 + 空响应体或 HTML 错误页」，浏览器侧既拿不到 error 码、也拿不到后端 message。
  // 本项目所有业务错误出口都返回 { error, message } JSON，因此"有 HTTP 状态但无 JSON 错误体"
  // 必然代表请求没有真正到达业务层，必须明确告知"后端不可达"，
  // 否则会被笼统显示成"请求失败（HTTP 500）"，让用户误以为接口本身出错。
  if (!error.code && (error.data == null || typeof error.data === 'string')) {
    return {
      code: 'PROXY_ERROR',
      title: '无法连接后端服务',
      detail: `代理返回了 HTTP ${error.status} 且没有业务错误体，说明请求未到达 Java 后端（通常为后端未启动或连接被拒）。请确认后端已启动后重试。`,
      raw: error
    }
  }

  const known = error.code ? ERROR_CODE_TEXT[error.code] : null
  const parts = []
  if (known) parts.push(known.detail)
  if (error.message) parts.push(error.message)
  if (error.upstreamStatus != null) parts.push(`上游状态码 ${error.upstreamStatus}`)
  if (error.code) parts.push(`错误码 ${error.code}`)

  return {
    code: error.code ?? null,
    title: known ? known.title : `请求失败（HTTP ${error.status}）`,
    detail: `${parts.filter(Boolean).join('；')}${fileName}`,
    raw: error
  }
}

export { ApiError }
export default {
  DOCUMENT_ENDPOINTS,
  DOCUMENT_STATUS,
  MAX_UPLOAD_BYTES,
  ALLOWED_EXTENSIONS,
  validateFileBeforeUpload,
  listDocuments,
  uploadDocument,
  getDocument,
  deleteDocument,
  describeDocumentError
}
