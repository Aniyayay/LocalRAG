/**
 * Ollama 状态控制器（PHASE 6-D-3）：轮询、去重、竞态保护、生命周期清理。
 *
 * **设计要点**（本模块不导入任何东西，因此可用 Node 内置测试运行器直接测试）：

 * 1. **固定 30 秒轮询**（`POLL_INTERVAL_MS = 30000`），且只有设置页会创建这个控制器；
 *    其他页面不会创建任何 Ollama 周期轮询。
 * 2. **不重复并发**：轮询/手动刷新共用同一个"在途请求"，在途期间再次刷新直接返回同一个 Promise。
 * 3. **较新结果优先**：模型切换完成后触发的刷新使用 `supersede` 语义，可以越过在途请求；
 *    旧请求即使更晚返回，也会因序号落后而被丢弃（不会把切换前的旧状态盖回来）。
 * 4. **后台暂停**：页面隐藏时停掉定时器；回到前台立即刷新一次并重启定时器。
 * 5. **销毁即止**：`dispose()` 之后清空定时器与可见性订阅，并且**不再写任何状态**
 *    （在途请求即使返回也会被丢弃）。
 * 6. **后端是唯一判断依据**：本控制器只搬运 `fetchStatus()` 的结果，不推断 Q&A READY。
 *
 * 依赖全部由外部注入（`fetchStatus` / `switchModel` / `describeError` / `scheduler` /
 * `visibility` / `now`），因此在浏览器里接真实 API，在测试里接可控桩。
 */

/** 状态轮询间隔（毫秒）：本阶段固定 30 秒，不做自适应。 */
export const POLL_INTERVAL_MS = 30000

/** 刷新原因（写入 state.lastReason，便于排障与测试断言）。 */
export const REFRESH_REASON = Object.freeze({
  INITIAL: 'initial',
  POLL: 'poll',
  MANUAL: 'manual',
  VISIBLE: 'visible',
  AFTER_SWITCH: 'after-switch'
})

/**
 * 状态初值。
 *
 * 之所以导出为常量并由调用方决定"用哪个对象承载状态"：
 * Vue 的 `reactive()` 只对**经过代理**的写入才会触发依赖通知；如果控制器持有普通对象、
 * 而组件用 `reactive()` 包了一层，那么代理读的是同一份底层对象，但写入不经过代理 →
 * 页面不会重新渲染。因此由 composable 先建 reactive 对象再交给控制器写入（见 `deps.state`）。
 */
export const INITIAL_OLLAMA_STATE = Object.freeze({
  /** idle | loading | success | error */
  status: 'idle',
  /** 最近一次成功获取的后端快照 */
  snapshot: null,
  /** 最近一次状态查询失败（已归一化） */
  statusError: null,
  /** 最近一次成功刷新的时间（Date） */
  lastLoadedAt: null,
  /** 最近一次发起刷新的时间（Date） */
  lastAttemptAt: null,
  /** 最近一次刷新原因 */
  lastReason: null,
  /** 是否有状态请求正在进行 */
  refreshing: false,
  /** 是否已启动轮询 */
  polling: false,
  /** 是否处于后台（隐藏）状态 */
  hidden: false,
  /** 是否已销毁 */
  disposed: false,
  /** 模型切换提交中 */
  submitting: false,
  /** 最近一次切换失败（已归一化） */
  submitError: null,
  /** 最近一次切换成功结果（后端 ModelSwitchResult） */
  submitResult: null
})

const defaultScheduler = {
  setInterval: (fn, ms) => setInterval(fn, ms),
  clearInterval: (handle) => clearInterval(handle)
}

/**
 * 创建控制器。
 *
 * @param {object} deps 依赖注入
 * @param {() => Promise<object>} deps.fetchStatus 查询状态
 * @param {(model: string) => Promise<object>} deps.switchModel 切换模型
 * @param {(error: unknown) => object} deps.describeError 错误归一化
 * @param {{setInterval: Function, clearInterval: Function}} [deps.scheduler] 定时器（测试可注入）
 * @param {{subscribe: (cb: (visible: boolean) => void) => (() => void)|void}|null} [deps.visibility]
 *        页面可见性源；`subscribe` 应返回取消订阅函数
 * @param {() => Date} [deps.now] 时钟
 * @param {number} [deps.pollIntervalMs] 轮询间隔（默认 30000）
 */
export function createOllamaStatusController(deps) {
  const {
    fetchStatus,
    switchModel,
    describeError,
    scheduler = defaultScheduler,
    visibility = null,
    now = () => new Date(),
    pollIntervalMs = POLL_INTERVAL_MS
  } = deps || {}

  if (typeof fetchStatus !== 'function') throw new TypeError('fetchStatus 必须是函数')
  if (typeof switchModel !== 'function') throw new TypeError('switchModel 必须是函数')
  if (typeof describeError !== 'function') throw new TypeError('describeError 必须是函数')

  /** 控制器状态：优先使用调用方传入的对象（Vue 场景传 reactive 代理，测试传普通对象）。 */
  const state = deps && deps.state ? deps.state : { ...INITIAL_OLLAMA_STATE }

  let timer = null
  let unsubscribeVisibility = null
  let seq = 0
  let appliedSeq = 0
  let inflight = null
  let inflightSeq = 0

  function clearTimer() {
    if (timer !== null) {
      scheduler.clearInterval(timer)
      timer = null
    }
  }

  function startTimer() {
    if (state.disposed || !state.polling || state.hidden || timer !== null) return
    timer = scheduler.setInterval(() => {
      refresh({ reason: REFRESH_REASON.POLL })
    }, pollIntervalMs)
  }

  /**
   * 刷新状态。
   *
   * @param {object} [options]
   * @param {string} [options.reason] 刷新原因（见 `REFRESH_REASON`）
   * @param {boolean} [options.supersede] true 表示"以最新为准"，允许越过在途请求
   * @returns {Promise<object|null>} 解析为本次快照（失败为 null）
   */
  function refresh(options = {}) {
    const { reason = REFRESH_REASON.MANUAL, supersede = false } = options
    if (state.disposed) return Promise.resolve(null)

    // 去重：轮询与手动刷新在途期间复用同一个请求
    if (inflight && !supersede) {
      return inflight
    }

    const mySeq = ++seq
    inflightSeq = mySeq
    state.lastAttemptAt = now()
    state.lastReason = reason
    state.refreshing = true
    if (state.snapshot === null) {
      state.status = 'loading'
    }

    const promise = (async () => {
      try {
        const snapshot = await fetchStatus()
        // 已销毁 / 更晚发起的请求已应用 → 丢弃本次结果（慢请求不覆盖新结果）
        if (state.disposed || mySeq < appliedSeq) {
          return null
        }
        appliedSeq = mySeq
        state.snapshot = snapshot
        state.statusError = null
        state.status = 'success'
        state.lastLoadedAt = now()
        return snapshot
      } catch (error) {
        if (state.disposed || mySeq < appliedSeq) {
          return null
        }
        appliedSeq = mySeq
        state.statusError = describeError(error)
        // 保留上一次成功的快照（页面仍可展示已知状态），但状态明确标记为 error
        state.status = 'error'
        return null
      } finally {
        if (inflightSeq === mySeq) {
          inflight = null
          if (!state.disposed) state.refreshing = false
        }
      }
    })()

    inflight = promise
    return promise
  }

  /**
   * 提交模型切换。
   *
   * - 提交期间再次调用直接返回 `{ok:false, reason:'BUSY'}`（阻止重复提交/并发点击）；
   * - 成功或失败后都会触发一次 `supersede` 刷新（后端状态是最终依据）；
   * - 失败时保留 `state.submitError`（刷新只更新状态字段，不清除它）。
   *
   * @param {string} model 目标模型
   * @param {object} [options]
   * @param {boolean} [options.refreshAfter=true] 是否在结束后刷新一次
   * @returns {Promise<{ok: boolean, result?: object, error?: object, reason?: string}>}
   */
  async function submitModel(model, options = {}) {
    const { refreshAfter = true } = options
    if (state.disposed) return { ok: false, reason: 'DISPOSED' }
    if (state.submitting) return { ok: false, reason: 'BUSY' }

    state.submitting = true
    state.submitError = null
    state.submitResult = null

    let ok = false
    let result = null
    let described = null
    try {
      result = await switchModel(model)
      ok = true
      if (!state.disposed) {
        state.submitResult = result
        state.submitError = null
      }
    } catch (error) {
      described = describeError(error)
      if (!state.disposed) {
        state.submitError = described
        state.submitResult = null
      }
    } finally {
      if (!state.disposed) state.submitting = false
    }

    if (refreshAfter && !state.disposed) {
      await refresh({ reason: REFRESH_REASON.AFTER_SWITCH, supersede: true })
    }

    if (ok) return { ok: true, result }
    return { ok: false, error: described }
  }

  /** 页面可见性变化（由浏览器事件或测试直接调用）。 */
  function handleVisibility(visible) {
    if (state.disposed) return
    const hidden = !visible
    if (hidden === state.hidden) return
    state.hidden = hidden
    if (hidden) {
      // 后台：暂停周期轮询
      clearTimer()
    } else {
      // 回到前台：立即刷新一次并重启定时器
      refresh({ reason: REFRESH_REASON.VISIBLE, supersede: true })
      startTimer()
    }
  }

  /** 启动：订阅可见性 + 立即刷新一次 + 开始 30 秒轮询。幂等。 */
  function start() {
    if (state.disposed || state.polling) return
    state.polling = true
    if (visibility && typeof visibility.subscribe === 'function') {
      const off = visibility.subscribe((visible) => handleVisibility(visible))
      if (typeof off === 'function') unsubscribeVisibility = off
    }
    if (!state.hidden) {
      refresh({ reason: REFRESH_REASON.INITIAL, supersede: true })
      startTimer()
    }
  }

  /** 暂停：停止定时器与可见性订阅（可再次 start 复用同一实例）。 */
  function stop() {
    state.polling = false
    clearTimer()
    if (typeof unsubscribeVisibility === 'function') {
      unsubscribeVisibility()
    }
    unsubscribeVisibility = null
  }

  /**
   * 销毁：停止一切并拒绝后续状态写入。
   * 组件卸载时调用；之后再返回的请求结果不会更新任何状态。
   */
  function dispose() {
    stop()
    state.disposed = true
  }

  return {
    state,
    start,
    stop,
    dispose,
    refresh,
    submitModel,
    handleVisibility,
    pollIntervalMs
  }
}
