/**
 * PHASE 6-D-3：Ollama 状态控制器测试（轮询 / 去重 / 竞态保护 / 生命周期）。
 *
 * 全部使用注入的假依赖（假调度器、假可见性源、可控 Promise），
 * 不使用真实定时器，因此断言是确定性的、可重复的。
 */
import test from 'node:test'
import assert from 'node:assert/strict'

import {
  INITIAL_OLLAMA_STATE,
  POLL_INTERVAL_MS,
  REFRESH_REASON,
  createOllamaStatusController
} from '../src/composables/ollamaStatusController.js'

/** 假调度器：记录 setInterval 调用，可手动 tick。 */
function makeFakeScheduler() {
  let seq = 0
  const timers = new Map()
  const registrations = []
  return {
    timers,
    registrations,
    setInterval(fn, ms) {
      const id = ++seq
      timers.set(id, fn)
      registrations.push({ id, ms })
      return id
    },
    clearInterval(id) {
      timers.delete(id)
    },
    tick() {
      for (const fn of [...timers.values()]) fn()
    },
    get activeTimers() {
      return timers.size
    }
  }
}

/** 假可见性源：可由测试主动切换前台/后台。 */
function makeFakeVisibility() {
  let listener = null
  let subscribeCount = 0
  let unsubscribeCount = 0
  return {
    source: {
      subscribe(cb) {
        listener = cb
        subscribeCount += 1
        return () => {
          listener = null
          unsubscribeCount += 1
        }
      }
    },
    emit(visible) {
      if (listener) listener(visible)
    },
    get counts() {
      return { subscribeCount, unsubscribeCount }
    },
    get hasListener() {
      return listener !== null
    }
  }
}

/** 可控 Promise：手动决定何时完成。 */
function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function makeController(overrides = {}) {
  const scheduler = overrides.scheduler || makeFakeScheduler()
  const visibility = overrides.visibility || null
  const fetchCalls = []
  const switchCalls = []
  const errorDescribed = []

  const controller = createOllamaStatusController({
    fetchStatus:
      overrides.fetchStatus ||
      (() => {
        fetchCalls.push(1)
        return Promise.resolve({ seq: fetchCalls.length })
      }),
    switchModel:
      overrides.switchModel ||
      ((model) => {
        switchCalls.push(model)
        return Promise.resolve({ model, previousModel: 'qwen2.5:7b', verified: true })
      }),
    describeError:
      overrides.describeError ||
      ((error) => {
        errorDescribed.push(error)
        return { title: '操作失败', detail: String(error?.message || error), code: error?.code || null, severe: error?.severe === true }
      }),
    scheduler,
    visibility,
    now: overrides.now || (() => new Date())
  })

  return { controller, scheduler, visibility, fetchCalls, switchCalls, errorDescribed }
}

// ---------------------------------------------------------------------------
// 轮询规则
// ---------------------------------------------------------------------------

test('首次进入（start）立即刷新一次，并注册 30 秒定时器', async () => {
  const { controller, scheduler, fetchCalls } = makeController()
  controller.start()
  await new Promise((r) => setImmediate(r)) // 等首次请求落地（假 fetch 立即 resolve）
  assert.equal(fetchCalls.length, 1, '首次进入应立即请求一次')
  assert.equal(scheduler.registrations.length, 1)
  assert.equal(scheduler.registrations[0].ms, POLL_INTERVAL_MS)
  assert.equal(POLL_INTERVAL_MS, 30000, '轮询间隔固定 30 秒')
  assert.equal(controller.state.polling, true)
  assert.equal(controller.state.lastReason, REFRESH_REASON.INITIAL)
})

test('定时器到点触发一次轮询请求', async () => {
  const { controller, scheduler, fetchCalls } = makeController()
  controller.start()
  await new Promise((r) => setImmediate(r))
  const before = fetchCalls.length
  scheduler.tick()
  await new Promise((r) => setImmediate(r))
  assert.equal(fetchCalls.length, before + 1)
  assert.equal(controller.state.lastReason, REFRESH_REASON.POLL)
})

test('start 幂等：重复调用不会创建第二个轮询任务', async () => {
  const { controller, scheduler } = makeController()
  controller.start()
  await new Promise((r) => setImmediate(r))
  controller.start()
  controller.start()
  await new Promise((r) => setImmediate(r))
  assert.equal(scheduler.registrations.length, 1, '整个控制器只有一处轮询')
  assert.equal(scheduler.activeTimers, 1)
})

test('切到后台暂停轮询，回到前台立即刷新并恢复定时器', async () => {
  const visibility = makeFakeVisibility()
  const { controller, scheduler, fetchCalls } = makeController({ visibility: visibility.source })
  controller.start()
  await new Promise((r) => setImmediate(r))
  assert.equal(fetchCalls.length, 1)
  assert.equal(scheduler.activeTimers, 1)

  // 后台：停掉定时器
  visibility.emit(false)
  assert.equal(controller.state.hidden, true)
  assert.equal(scheduler.activeTimers, 0, '后台必须暂停周期轮询')

  // 前台：立即刷新一次 + 恢复定时器
  const before = fetchCalls.length
  visibility.emit(true)
  await new Promise((r) => setImmediate(r))
  assert.equal(controller.state.hidden, false)
  assert.equal(fetchCalls.length, before + 1, '回到前台应立即刷新一次')
  assert.equal(controller.state.lastReason, REFRESH_REASON.VISIBLE)
  assert.equal(scheduler.activeTimers, 1, '回到前台应恢复轮询')
})

test('可见性事件重复时不会重复处理', async () => {
  const visibility = makeFakeVisibility()
  const { controller, fetchCalls } = makeController({ visibility: visibility.source })
  controller.start()
  await new Promise((r) => setImmediate(r))
  const before = fetchCalls.length
  visibility.emit(true) // 已经在前后台一致，应被忽略
  await new Promise((r) => setImmediate(r))
  assert.equal(fetchCalls.length, before)
})

test('离开页面（dispose）：停止轮询并取消可见性订阅，之后不再发请求', async () => {
  const visibility = makeFakeVisibility()
  const { controller, scheduler, fetchCalls } = makeController({ visibility: visibility.source })
  controller.start()
  await new Promise((r) => setImmediate(r))
  assert.equal(visibility.hasListener, true)

  controller.dispose()
  assert.equal(controller.state.disposed, true)
  assert.equal(scheduler.activeTimers, 0, '销毁后不得残留定时器')
  assert.equal(visibility.hasListener, false, '销毁后必须取消可见性监听')
  assert.equal(visibility.counts.unsubscribeCount, 1)

  const before = fetchCalls.length
  await controller.refresh({ reason: REFRESH_REASON.MANUAL })
  assert.equal(fetchCalls.length, before, '销毁后刷新请求不再发出')
})

test('组件销毁后在途请求返回时不再更新状态', async () => {
  const pending = deferred()
  const { controller } = makeController({ fetchStatus: () => pending.promise })
  controller.start()
  assert.equal(controller.state.refreshing, true)
  const statusBeforeDispose = controller.state.status
  controller.dispose()
  pending.resolve({ config: { model: 'late-model' }, qa: { ready: true } })
  await new Promise((r) => setImmediate(r))
  assert.equal(controller.state.snapshot, null, '销毁后不得写入快照')
  assert.equal(controller.state.status, statusBeforeDispose, '销毁后不得再修改状态字段')
  assert.equal(controller.state.lastLoadedAt, null, '销毁后不得写入刷新时间')
})

// ---------------------------------------------------------------------------
// 去重与竞态
// ---------------------------------------------------------------------------

test('轮询期间手动刷新不会并发重复请求（复用同一个在途 Promise）', async () => {
  const pending = deferred()
  let calls = 0
  const { controller } = makeController({
    fetchStatus: () => {
      calls += 1
      return pending.promise
    }
  })
  controller.start()
  assert.equal(calls, 1)
  const p1 = controller.refresh({ reason: REFRESH_REASON.MANUAL })
  const p2 = controller.refresh({ reason: REFRESH_REASON.MANUAL })
  assert.equal(calls, 1, '在途期间不得重复发起请求')
  assert.equal(p1, p2, '应返回同一个在途 Promise')
  pending.resolve({ qa: { ready: true } })
  await Promise.all([p1, p2])
  assert.equal(controller.state.snapshot?.qa?.ready, true)
})

test('较慢的旧请求不会覆盖较新的结果（supersede 语义）', async () => {
  const slow = deferred()
  const fast = deferred()
  const calls = []
  const scheduler = makeFakeScheduler()
  const controller = createOllamaStatusController({
    fetchStatus: () => {
      const entry = calls.length === 0 ? slow : fast
      calls.push(entry)
      return entry.promise
    },
    switchModel: () => Promise.resolve({}),
    describeError: (e) => ({ title: 'x', detail: String(e), severe: false }),
    // 必须注入假调度器：默认调度器会创建真实 30 秒定时器，让测试进程无法退出
    scheduler
  })

  controller.start() // 发起第 1 次（慢）
  assert.equal(calls.length, 1)

  // 模型切换后触发的新刷新（supersede）：允许越过在途请求
  const newer = controller.refresh({ reason: REFRESH_REASON.AFTER_SWITCH, supersede: true })
  assert.equal(calls.length, 2, 'supersede 刷新应发起新的请求')

  fast.resolve({ qa: { ready: true }, consistency: { runtimeModel: 'new-model' } })
  await newer
  assert.equal(controller.state.snapshot.consistency.runtimeModel, 'new-model')

  // 旧请求更晚返回 → 必须被丢弃
  slow.resolve({ qa: { ready: false }, consistency: { runtimeModel: 'old-model' } })
  await new Promise((r) => setImmediate(r))
  assert.equal(
    controller.state.snapshot.consistency.runtimeModel,
    'new-model',
    '旧请求的结果不得覆盖较新的状态'
  )
  assert.equal(controller.state.status, 'success')
  controller.dispose()
})

test('状态查询失败：归一化错误并保留上一次快照', async () => {
  let attempt = 0
  const { controller, errorDescribed } = makeController({
    fetchStatus: () => {
      attempt += 1
      if (attempt === 1) return Promise.resolve({ qa: { ready: true }, marker: 'first' })
      return Promise.reject(Object.assign(new Error('后端未启动'), { code: 'NETWORK' }))
    }
  })

  await controller.refresh({ reason: REFRESH_REASON.MANUAL })
  assert.equal(controller.state.marker, undefined)
  assert.equal(controller.state.snapshot.marker, 'first')
  assert.equal(controller.state.status, 'success')

  await controller.refresh({ reason: REFRESH_REASON.MANUAL })
  assert.equal(controller.state.status, 'error')
  assert.equal(controller.state.statusError.title, '操作失败')
  assert.equal(errorDescribed.length, 1)
  assert.equal(controller.state.snapshot.marker, 'first', '失败时保留上次成功快照供页面继续展示')
})

// ---------------------------------------------------------------------------
// 模型切换
// ---------------------------------------------------------------------------

test('模型切换成功：记录结果并立即刷新一次（supersede）', async () => {
  const { controller, switchCalls } = makeController()
  const result = await controller.submitModel('deepseek-r1:7b')
  assert.equal(result.ok, true)
  assert.equal(result.result.model, 'deepseek-r1:7b')
  assert.deepEqual(switchCalls, ['deepseek-r1:7b'])
  assert.equal(controller.state.submitting, false)
  assert.equal(controller.state.submitError, null)
  assert.equal(controller.state.submitResult.model, 'deepseek-r1:7b')
  assert.equal(controller.state.lastReason, REFRESH_REASON.AFTER_SWITCH)
})

test('模型切换失败：保留错误、触发刷新、不返回成功', async () => {
  const failure = Object.assign(new Error('目标模型未安装'), {
    code: 'MODEL_NOT_INSTALLED',
    severe: false
  })
  const { controller } = makeController({ switchModel: () => Promise.reject(failure) })

  const result = await controller.submitModel('nope:latest')
  assert.equal(result.ok, false)
  assert.equal(result.error.code, 'MODEL_NOT_INSTALLED')
  assert.equal(controller.state.submitError.code, 'MODEL_NOT_INSTALLED')
  assert.equal(controller.state.submitResult, null, '失败时不得留下成功结果')
  assert.equal(controller.state.submitting, false)
  assert.equal(controller.state.lastReason, REFRESH_REASON.AFTER_SWITCH, '失败后也应刷新一次以同步后端真实状态')
})

test('严重错误（CONSISTENCY_BROKEN）标记为 severe，且不会显示为成功', async () => {
  const failure = Object.assign(new Error('运行时与配置无法恢复一致'), {
    code: 'CONSISTENCY_BROKEN',
    severe: true
  })
  const { controller } = makeController({ switchModel: () => Promise.reject(failure) })
  const result = await controller.submitModel('deepseek-r1:7b')
  assert.equal(result.ok, false)
  assert.equal(result.error.severe, true)
  assert.equal(controller.state.submitError.severe, true)
  assert.equal(controller.state.submitResult, null)
})

test('重复提交被阻止：提交期间的第二次调用直接返回 BUSY，且不重复调用后端', async () => {
  const pending = deferred()
  let calls = 0
  const { controller } = makeController({
    switchModel: (model) => {
      calls += 1
      return pending.promise.then(() => ({ model }))
    }
  })

  const first = controller.submitModel('deepseek-r1:7b')
  assert.equal(controller.state.submitting, true)

  const second = await controller.submitModel('deepseek-r1:7b')
  assert.equal(second.ok, false)
  assert.equal(second.reason, 'BUSY')
  assert.equal(calls, 1, '提交期间的重复点击不得触发第二次后端调用')

  pending.resolve()
  const firstResult = await first
  assert.equal(firstResult.ok, true)
  assert.equal(controller.state.submitting, false)
})

test('销毁后提交直接拒绝，不再调用后端', async () => {
  let calls = 0
  const { controller } = makeController({
    switchModel: (model) => {
      calls += 1
      return Promise.resolve({ model })
    }
  })
  controller.dispose()
  const result = await controller.submitModel('deepseek-r1:7b')
  assert.equal(result.ok, false)
  assert.equal(result.reason, 'DISPOSED')
  assert.equal(calls, 0)
})

test('模型切换后触发的新刷新不会清掉刚设置的提交结果', async () => {
  const { controller } = makeController()
  await controller.submitModel('deepseek-r1:7b')
  assert.equal(controller.state.submitResult.model, 'deepseek-r1:7b')
  assert.equal(controller.state.submitError, null)
  assert.ok(controller.state.snapshot, '刷新已执行并落地')
})

test('控制器写入调用方传入的 state 对象（Vue 场景传 reactive 代理，保证响应式更新）', async () => {
  // 背景：Vue 的 reactive() 只有在"经过代理"的写入上才会触发依赖通知。
  // 因此控制器必须写入调用方提供的对象，而不是自己 new 一个普通对象。
  const externalState = { ...INITIAL_OLLAMA_STATE }
  const controller = createOllamaStatusController({
    state: externalState,
    fetchStatus: () => Promise.resolve({ qa: { ready: true }, marker: 'external' }),
    switchModel: () => Promise.resolve({ model: 'm' }),
    describeError: (e) => ({ title: 'x', detail: String(e), severe: false }),
    scheduler: makeFakeScheduler()
  })

  assert.equal(controller.state, externalState, '控制器状态就是传入的对象（同一个引用）')
  await controller.refresh({ reason: REFRESH_REASON.MANUAL })
  assert.equal(externalState.status, 'success', '写入必须发生在传入对象上')
  assert.equal(externalState.snapshot.marker, 'external')
  assert.ok(externalState.lastLoadedAt instanceof Date)
})

