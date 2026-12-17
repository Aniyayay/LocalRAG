/**
 * 设置页专用的 Ollama 状态 composable（PHASE 6-D-3）。
 *
 * 职责边界：
 * - **只有系统设置页**会调用它 → 全应用只有一处 30 秒轮询（符合"其他页面不得自行创建
 *   Ollama 周期轮询 / 不得在多个组件重复创建相同轮询任务"）；
 * - 把浏览器可见性事件接到控制器上；组件卸载时 `dispose()`，卸载后不再更新页面状态；
 * - 状态本身被 `reactive()` 包一层供模板使用，控制器改动的是同一个底层对象，因此响应式成立。
 *
 * 真正的轮询/去重/竞态保护逻辑在 `ollamaStatusController.js`（纯函数、可单测），
 * 本文件只做"接线"，避免把可测逻辑埋进 Vue 生命周期里。
 */
import { onUnmounted, reactive } from 'vue'

import { describeOllamaError, getOllamaStatus, putOllamaModel } from '@/api/ollama'
import { INITIAL_OLLAMA_STATE, createOllamaStatusController } from './ollamaStatusController'

/**
 * 浏览器页面可见性源；非浏览器环境（如 Node 测试）返回 null。
 *
 * @returns {{subscribe: (cb: (visible: boolean) => void) => () => void}|null}
 */
function createBrowserVisibility() {
  if (typeof document === 'undefined' || typeof document.addEventListener !== 'function') {
    return null
  }
  return {
    subscribe(cb) {
      const handler = () => cb(document.visibilityState !== 'hidden')
      document.addEventListener('visibilitychange', handler)
      return () => document.removeEventListener('visibilitychange', handler)
    }
  }
}

/**
 * 创建并返回设置页使用的控制器视图。
 *
 * @returns {{
 *   state: object,
 *   pollIntervalMs: number,
 *   start: () => void,
 *   stop: () => void,
 *   refresh: (options?: object) => Promise<object|null>,
 *   submitModel: (model: string, options?: object) => Promise<object>,
 *   handleVisibility: (visible: boolean) => void
 * }}
 */
export function useOllamaStatus() {
  // 先建 reactive 对象、再交给控制器写入：
  // 若反过来（控制器持有普通对象 + `reactive(controller.state)`），写入不经过代理，
  // Vue 收不到依赖通知，页面不会重新渲染。
  const state = reactive({ ...INITIAL_OLLAMA_STATE })

  const controller = createOllamaStatusController({
    state,
    fetchStatus: () => getOllamaStatus(),
    switchModel: (model) => putOllamaModel(model),
    describeError: describeOllamaError,
    visibility: createBrowserVisibility()
  })

  onUnmounted(() => {
    // 卸载即销毁：停定时器、取消可见性订阅，并拒收在途结果
    controller.dispose()
  })

  return {
    state,
    pollIntervalMs: controller.pollIntervalMs,
    start: controller.start,
    stop: controller.stop,
    refresh: controller.refresh,
    submitModel: controller.submitModel,
    handleVisibility: controller.handleVisibility
  }
}

export default useOllamaStatus
