/**
 * 系统/服务状态接口封装（PHASE 5-A）。
 *
 * 只封装后端**已存在**的三个只读接口，不新增、不改造后端契约：
 * - GET /api/health            Java 自身健康（不含 Python / Ollama 状态）
 * - GET /api/index/status      业务就绪状态 + 索引统计（**JSON 为 snake_case**）
 * - GET /api/internal/health   Java 转发 Python 内部服务健康（含 ollama 可达性）
 *
 * 约定：/api/index/status 的字段名是 snake_case（Java 侧用 @JsonProperty 固定），
 * 而其余业务接口是 camelCase；为避免组件里到处判断命名风格，
 * 这里统一通过 `normalizeIndexStatus()` 转成 camelCase 再交给上层使用，
 * 同时保留 `raw` 字段以便排查原始响应。
 */
import { http } from './http'

export const SYSTEM_ENDPOINTS = Object.freeze({
  health: '/api/health',
  indexStatus: '/api/index/status',
  internalHealth: '/api/internal/health'
})

/** Java 自身健康。 */
export function getHealth(options = {}) {
  return http.get(SYSTEM_ENDPOINTS.health, { timeout: 8000, ...options })
}

/** 业务就绪状态与索引统计（原始 snake_case 响应）。 */
export function getIndexStatus(options = {}) {
  return http.get(SYSTEM_ENDPOINTS.indexStatus, { timeout: 8000, ...options })
}

/** 内部 AI（Python）健康，含 Ollama 可达性；Python 不可用时抛 ApiError（502/504）。 */
export function getInternalHealth(options = {}) {
  return http.get(SYSTEM_ENDPOINTS.internalHealth, { timeout: 8000, ...options })
}

/**
 * 把 /api/index/status 的 snake_case 响应转成 camelCase。
 *
 * @param {object|null} raw 后端原始响应
 * @returns {object|null} 归一化后的对象；入参为空时返回 null
 */
export function normalizeIndexStatus(raw) {
  if (!raw || typeof raw !== 'object') return null
  const recovery = raw.last_recovery && typeof raw.last_recovery === 'object' ? raw.last_recovery : null
  return {
    status: raw.status ?? 'UNKNOWN',
    ready: Boolean(raw.ready),
    degraded: Boolean(raw.degraded),
    reason: raw.reason ?? '',
    updatedAt: raw.updated_at ?? null,
    recoveryPhase: raw.recovery_phase ?? null,
    lastRecoverySuccess: raw.last_recovery_success ?? null,
    lastRecoveryAt: raw.last_recovery_at ?? null,
    indexAvailable: Boolean(raw.index_available),
    indexError: raw.index_error ?? null,
    documentCount: raw.document_count ?? null,
    chunkCount: raw.chunk_count ?? null,
    faissReady: raw.faiss_ready ?? null,
    bm25Ready: raw.bm25_ready ?? null,
    indexBuilt: raw.index_built ?? null,
    embeddingLoaded: raw.embedding_loaded ?? null,
    lastRecovery: recovery
      ? {
          success: Boolean(recovery.success),
          readyDocuments: recovery.ready_documents ?? null,
          readyChunks: recovery.ready_chunks ?? null,
          deletingSucceeded: recovery.deleting_succeeded ?? null,
          deletingFailed: recovery.deleting_failed ?? null,
          pendingSucceeded: recovery.pending_succeeded ?? null,
          pendingFailed: recovery.pending_failed ?? null,
          indexRebuilt: recovery.index_rebuilt ?? null,
          rebuildError: recovery.rebuild_error ?? null,
          reason: recovery.reason ?? '',
          finishedAt: recovery.finished_at ?? null
        }
      : null,
    raw
  }
}

export { http }
