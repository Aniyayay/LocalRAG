/**
 * 服务就绪状态（PHASE 5-A）。
 *
 * 状态机：
 *   UNKNOWN   初始，尚未检测
 *   OFFLINE   Java 后端不可达（网络错误 / 连接超时）
 *   NOT_READY /api/index/status 返回 ready=false（启动恢复中或恢复失败）
 *   DEGRADED  ready=true 但 degraded=true（存在非阻断问题）
 *   READY     一切正常
 *
 * 轮询策略（本阶段要求）：
 *   - NOT_READY：每 3 秒一次（尽快发现恢复完成）；
 *   - OFFLINE / UNKNOWN：每 5 秒一次（后端尚未启动时不必高频打扰）；
 *   - READY / DEGRADED：降为每 30 秒一次（停止高频轮询，仅做回归探测）。
 *
 * 该 composable 是模块级单例：App.vue 与 StatusBanner.vue 共享同一份状态与同一个定时器，
 * 不会因为多处调用产生多份轮询。本阶段不实现复杂状态面板，只暴露最小字段。
 */
import { reactive, readonly } from 'vue'

import { ApiError } from '@/api/http'
import { getIndexStatus, getInternalHealth, normalizeIndexStatus } from '@/api/system'

export const READINESS_STATUS = Object.freeze({
  UNKNOWN: 'UNKNOWN',
  OFFLINE: 'OFFLINE',
  NOT_READY: 'NOT_READY',
  DEGRADED: 'DEGRADED',
  READY: 'READY'
})

export const POLL_INTERVAL = Object.freeze({
  NOT_READY: 3000,
  OFFLINE: 5000,
  READY: 30000
})

const state = reactive({
  status: READINESS_STATUS.UNKNOWN,
  ready: false,
  degraded: false,
  reason: '',
  javaOnline: null,
  index: null,
  python: null,
  ollama: null,
  lastCheckedAt: null,
  error: null,
  checking: false
})

let timer = null
let inflight = null
let started = false

/** 根据当前状态决定下一次轮询间隔。 */
function nextInterval() {
  if (state.status === READINESS_STATUS.NOT_READY) return POLL_INTERVAL.NOT_READY
  if (state.status === READINESS_STATUS.READY || state.status === READINESS_STATUS.DEGRADED) {
    return POLL_INTERVAL.READY
  }
  return POLL_INTERVAL.OFFLINE
}

function schedule() {
  clearTimer()
  timer = setTimeout(() => {
    timer = null
    // PHASE 5-B-1 收尾修正（两处调用点，均在下一行）：
    // 1) 原为 check()，但本模块定义的函数名是 runCheck()，运行时抛 ReferenceError；
    // 2) 仅改成 runCheck() 仍不行：runCheck() 不负责重新排定定时器，
    //    只有 refresh() 会在完成后调用 schedule()（见第 146-154 行），
    //    因此定时回调必须走 refresh()，否则轮询只会执行一次。
    // 此处只纠正调用目标，不改变任何轮询间隔（3s/5s/30s）与请求逻辑。
    refresh()
  }, nextInterval())
}

function clearTimer() {
  if (timer) {
    clearTimeout(timer)
    timer = null
  }
}

/** 把内部 AI 健康附加到状态上（失败不影响主判定）。 */
async function probeInternal() {
  try {
    const payload = await getInternalHealth({ timeout: 8000 })
    state.python = payload?.health ?? null
    state.ollama = payload?.health?.ollama ?? null
  } catch (error) {
    state.python = {
      status: 'unavailable',
      error: error instanceof ApiError ? { code: error.code, status: error.status } : null
    }
    state.ollama = null
  }
}

async function runCheck() {
  state.checking = true
  state.error = null
  try {
    const raw = await getIndexStatus({ timeout: 8000 })
    const index = normalizeIndexStatus(raw)
    state.javaOnline = true
    state.index = index
    state.ready = Boolean(index?.ready)
    state.degraded = Boolean(index?.degraded)
    state.reason = index?.reason || ''
    state.status = state.ready
      ? state.degraded
        ? READINESS_STATUS.DEGRADED
        : READINESS_STATUS.READY
      : READINESS_STATUS.NOT_READY
    await probeInternal()
  } catch (error) {
    state.index = null
    state.python = null
    state.ollama = null
    state.ready = false
    state.degraded = false
    state.javaOnline = false
    state.status = READINESS_STATUS.OFFLINE
    // /api/index/status 在 Java 侧恒为 200（不受就绪门闸拦截），
    // 因此任何非 2xx 都意味着“代理目标不是本项目后端”或“后端不可用”，
    // 这里统一按 OFFLINE 处理，避免把连接问题误显示成“服务未就绪”。
    if (error instanceof ApiError && error.isTimeout) {
      state.reason = '请求后端超时（127.0.0.1:8080）'
    } else if (error instanceof ApiError && error.isHttp) {
      const codePart = error.code ? ` ${error.code}` : ''
      const upstream = error.upstreamStatus ? `（上游 ${error.upstreamStatus}）` : ''
      state.reason =
        error.status === 404
          ? '未找到 /api/index/status（HTTP 404）：8080 端口上可能不是本项目后端，或 Java 尚未启动'
          : `后端返回 HTTP ${error.status}${codePart}${upstream}`
    } else if (error instanceof ApiError && error.isAborted) {
      state.reason = '请求已被取消'
    } else {
      state.reason = '无法连接后端服务（127.0.0.1:8080）'
    }
    state.error = error
  } finally {
    state.lastCheckedAt = new Date().toISOString()
    state.checking = false
  }
}

/** 立即检测一次，并（若已启动）重新排定下一次轮询。 */
export function refresh() {
  if (inflight) return inflight
  inflight = runCheck().finally(() => {
    inflight = null
    if (started) schedule()
  })
  return inflight
}

/** 启动轮询（幂等）。 */
export function start() {
  if (started) return
  started = true
  refresh()
}

/** 停止轮询并清理定时器。 */
export function stop() {
  started = false
  clearTimer()
}

/**
 * 组合式入口：组件通过它读取状态、手动刷新、控制轮询。
 * 返回的 state 为只读代理，避免组件误改。
 */
export function useReadiness() {
  return {
    state: readonly(state),
    refresh,
    start,
    stop
  }
}

export default useReadiness
