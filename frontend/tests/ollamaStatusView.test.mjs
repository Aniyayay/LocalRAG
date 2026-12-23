/**
 * PHASE 6-D-3：Ollama 状态展示映射测试（`ollamaStatusView.js`，纯函数）。
 *
 * 重点覆盖：
 * - 六类展示场景（不可达 / 模型列表读取失败 / 当前模型不存在 / 预检查失败 /
 *   配置与运行时不一致 / 完整就绪）；
 * - **不自行推断 Q&A READY**：`qaReady` 严格等于后端 `qa.ready`。
 */
import test from 'node:test'
import assert from 'node:assert/strict'

import {
  OLLAMA_VIEW_KIND,
  canSwitchModel,
  describeOllamaSnapshot,
  looksLikeOllamaSnapshot,
  resolveOllamaKind
} from '../src/composables/ollamaStatusView.js'

/** 构造一份"完整就绪"的后端快照（后续用例在此基础上改字段）。 */
function readySnapshot(overrides = {}) {
  const base = {
    config: {
      baseUrl: 'http://127.0.0.1:11434',
      model: 'qwen2.5:7b',
      proxyMode: 'system',
      proxySource: 'default',
      baseUrlSource: 'default',
      modelSource: 'file',
      configPath: 'D:\\x\\config\\localrag.properties',
      fileExists: true,
      valid: true,
      errors: [],
      warnings: []
    },
    connection: {
      pythonAvailable: true,
      reachable: true,
      state: 'REACHABLE',
      version: '0.40.21',
      reason: null,
      errorKind: null
    },
    models: {
      listAvailable: true,
      count: 2,
      installed: ['qwen2.5:7b', 'deepseek-r1:7b'],
      configuredModelExists: true
    },
    qa: {
      ready: true,
      showOk: true,
      showSupported: true,
      reason: null,
      runtimeModel: 'qwen2.5:7b',
      runtimeMatchesConfig: true,
      checks: [
        { name: 'reachable', ok: true, detail: 'Ollama 可达，版本 0.40.21' },
        { name: 'tags', ok: true, detail: '/api/tags 成功，共 2 个模型' },
        { name: 'modelInstalled', ok: true, detail: '模型 qwen2.5:7b 已安装' },
        { name: 'show', ok: true, detail: '/api/show 成功（family=qwen2）' }
      ],
      note: '预检查通过只代表可连接且模型信息可读'
    },
    consistency: {
      configuredModel: 'qwen2.5:7b',
      runtimeModel: 'qwen2.5:7b',
      consistent: true,
      syncState: 'SKIPPED',
      syncError: null,
      switchPending: false,
      consistencyBroken: false,
      consistencyError: null
    },
    checkedAt: '2026-12-14T05:22:23Z'
  }
  return { ...base, ...overrides }
}

test('完整就绪：展示为 READY，且 Q&A 标签来自后端', () => {
  const view = describeOllamaSnapshot(readySnapshot())
  assert.equal(view.kind, OLLAMA_VIEW_KIND.READY)
  assert.equal(view.qaReady, true)
  assert.equal(view.qaLabel, 'Q&A 就绪')
  assert.equal(view.tone, 'success')
  assert.equal(view.connection.label, '已连接 · v0.40.21')
  assert.equal(view.models.label, '2 个已安装模型')
  assert.equal(view.config.modelLabel, '已安装')
  assert.equal(view.checks.length, 4)
})

test('服务不可达：可连接=false → UNREACHABLE，且 Q&A 不可用', () => {
  const snapshot = readySnapshot({
    connection: {
      pythonAvailable: true,
      reachable: false,
      state: 'UNREACHABLE',
      version: null,
      reason: '无法连接 Ollama（/api/version）：连接被拒绝',
      errorKind: 'unreachable'
    },
    models: { listAvailable: false, count: null, installed: null, configuredModelExists: null },
    qa: {
      ready: false,
      showOk: null,
      showSupported: null,
      reason: '无法连接 Ollama（/api/version）：连接被拒绝',
      runtimeModel: 'qwen2.5:7b',
      runtimeMatchesConfig: true,
      checks: [],
      note: null
    },
    consistency: {
      configuredModel: 'qwen2.5:7b',
      runtimeModel: 'qwen2.5:7b',
      consistent: true,
      syncState: 'SKIPPED',
      syncError: null,
      switchPending: false,
      consistencyBroken: false,
      consistencyError: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.UNREACHABLE)
  assert.equal(view.qaReady, false)
  assert.equal(view.connection.label, '未连接（UNREACHABLE）')
  assert.equal(view.models.label, '模型列表读取失败')
  assert.equal(view.config.modelLabel, '未知（模型列表未读取）')
  assert.match(view.reason, /连接被拒绝/)
})

test('模型列表读取失败：listAvailable=false（与空列表区分）', () => {
  const snapshot = readySnapshot({
    models: { listAvailable: false, count: null, installed: null, configuredModelExists: null },
    qa: {
      ready: false,
      showOk: null,
      showSupported: null,
      reason: '模型列表读取失败：Ollama 返回 HTTP 500（/api/tags）',
      runtimeModel: 'qwen2.5:7b',
      runtimeMatchesConfig: true,
      checks: [],
      note: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.MODELS_UNAVAILABLE)
  assert.equal(view.models.listAvailable, false)
  assert.equal(view.models.count, null)
  assert.deepEqual(view.models.installed, [])
  assert.equal(view.qaReady, false)
})

test('模型列表为空：listAvailable=true 且 count=0，文案不同于读取失败', () => {
  const snapshot = readySnapshot({
    models: { listAvailable: true, count: 0, installed: [], configuredModelExists: false },
    qa: {
      ready: false,
      showOk: null,
      showSupported: null,
      reason: '已连接，但没有任何可用模型（本应用不会自动下载模型）',
      runtimeModel: 'qwen2.5:7b',
      runtimeMatchesConfig: true,
      checks: [],
      note: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.models.listAvailable, true)
  assert.equal(view.models.count, 0)
  assert.equal(view.models.label, '已连接，但没有任何可用模型')
  assert.equal(view.kind, OLLAMA_VIEW_KIND.MODEL_MISSING)
  assert.equal(view.config.modelLabel, '不在已安装列表中')
})

test('当前模型不存在：只提示缺失，不替换配置值', () => {
  const snapshot = readySnapshot({
    models: { listAvailable: true, count: 1, installed: ['deepseek-r1:7b'], configuredModelExists: false },
    qa: {
      ready: false,
      showOk: null,
      showSupported: null,
      reason: '已连接，但配置的模型 qwen2.5:7b 不在已安装列表中（本应用不会自动下载模型）',
      runtimeModel: 'qwen2.5:7b',
      runtimeMatchesConfig: true,
      checks: [],
      note: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.MODEL_MISSING)
  assert.equal(view.config.model, 'qwen2.5:7b', '配置值原样展示，不被替换为列表里的其他模型')
  assert.equal(view.models.configuredModelExists, false)
  assert.equal(view.qaReady, false)
})

test('预检查失败（/api/show 未通过）', () => {
  const snapshot = readySnapshot({
    qa: {
      ready: false,
      showOk: false,
      showSupported: false,
      reason: '该 Ollama 版本可能不支持 /api/show，无法确认模型信息（不标记 Q&A READY）',
      runtimeModel: 'qwen2.5:7b',
      runtimeMatchesConfig: true,
      checks: [
        { name: 'reachable', ok: true, detail: 'ok' },
        { name: 'tags', ok: true, detail: 'ok' },
        { name: 'modelInstalled', ok: true, detail: 'ok' },
        { name: 'show', ok: false, detail: '不支持' }
      ],
      note: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.PRECHECK_FAILED)
  assert.equal(view.showOk, false)
  assert.equal(view.showSupported, false)
  assert.equal(view.qaReady, false)
})

test('配置与运行时不一致', () => {
  const snapshot = readySnapshot({
    consistency: {
      configuredModel: 'qwen2.5:7b',
      runtimeModel: 'deepseek-r1:7b',
      consistent: false,
      syncState: 'FAILED',
      syncError: '无法对齐运行时模型',
      switchPending: false,
      consistencyBroken: false,
      consistencyError: null
    },
    qa: {
      ready: false,
      showOk: true,
      showSupported: true,
      reason: '运行时模型（deepseek-r1:7b）与配置模型（qwen2.5:7b）不一致',
      runtimeModel: 'deepseek-r1:7b',
      runtimeMatchesConfig: false,
      checks: [],
      note: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.INCONSISTENT)
  assert.equal(view.consistency.consistent, false)
  assert.equal(view.consistency.syncState, 'FAILED')
  assert.equal(view.qaReady, false)
})

test('一致性异常（CONSISTENCY_BROKEN）优先于其他场景且为危险级别', () => {
  const snapshot = readySnapshot({
    consistency: {
      configuredModel: 'qwen2.5:7b',
      runtimeModel: 'deepseek-r1:7b',
      consistent: false,
      syncState: 'SKIPPED',
      syncError: null,
      switchPending: false,
      consistencyBroken: true,
      consistencyError: '配置文件回滚失败'
    },
    qa: {
      ready: false,
      showOk: true,
      showSupported: true,
      reason: '运行时与持久化配置无法恢复一致：配置文件回滚失败',
      runtimeModel: 'deepseek-r1:7b',
      runtimeMatchesConfig: false,
      checks: [],
      note: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.CONSISTENCY_BROKEN)
  assert.equal(view.tone, 'danger')
  assert.equal(view.consistency.consistencyBroken, true)
  assert.equal(view.qaReady, false)
})

test('配置非法：优先展示配置问题，且后续字段仍可安全读取', () => {
  const snapshot = readySnapshot({
    config: {
      baseUrl: 'http://127.0.0.1:11434',
      model: 'qwen2.5:7b',
      proxyMode: 'system',
      proxySource: 'default',
      baseUrlSource: 'default',
      modelSource: 'default',
      configPath: 'D:\\x\\config\\localrag.properties',
      fileExists: false,
      valid: false,
      errors: ['Ollama 代理配置非法（来源 file）：代理配置只能是 system/direct 或 true/false'],
      warnings: []
    },
    qa: {
      ready: false,
      showOk: null,
      showSupported: null,
      reason: 'Ollama 配置非法：Ollama 代理配置非法（来源 file）…',
      runtimeModel: 'qwen2.5:7b',
      runtimeMatchesConfig: true,
      checks: [],
      note: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.CONFIG_INVALID)
  assert.equal(view.config.valid, false)
  assert.equal(view.config.errors.length, 1)
})

test('Python 内部服务不可用', () => {
  const snapshot = readySnapshot({
    connection: {
      pythonAvailable: false,
      reachable: false,
      state: 'UNKNOWN',
      version: null,
      reason: '无法连接内部 AI 服务，连接被拒绝或不可达',
      errorKind: 'python_unavailable'
    },
    models: { listAvailable: false, count: null, installed: null, configuredModelExists: null },
    qa: {
      ready: false,
      showOk: null,
      showSupported: null,
      reason: '内部 AI 服务不可用：无法连接内部 AI 服务，连接被拒绝或不可达',
      runtimeModel: null,
      runtimeMatchesConfig: false,
      checks: [],
      note: null
    },
    consistency: {
      configuredModel: 'qwen2.5:7b',
      runtimeModel: null,
      consistent: false,
      syncState: 'SKIPPED',
      syncError: null,
      switchPending: false,
      consistencyBroken: false,
      consistencyError: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.PYTHON_DOWN)
  assert.equal(view.connection.label, '内部 AI 服务不可用')
  assert.equal(view.qaReady, false)
})

test('空快照（尚未加载）：UNKNOWN，不抛异常', () => {
  const view = describeOllamaSnapshot(null)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.UNKNOWN)
  assert.equal(view.hasSnapshot, false)
  assert.equal(view.recognized, false)
  assert.equal(view.qaReady, false)
  assert.deepEqual(view.checks, [])
  assert.equal(view.connection.label, '未连接（UNKNOWN）')
  assert.equal(resolveOllamaKind(undefined), OLLAMA_VIEW_KIND.UNKNOWN)
})

test('无法识别的响应（例如代理/网关错误 JSON）：UNRECOGNIZED，而不是误报"预检查未通过"', () => {
  const view = describeOllamaSnapshot({ error: 'NOT_FOUND', message: 'stub: GET /api/ollama/status' })
  assert.equal(view.kind, OLLAMA_VIEW_KIND.UNRECOGNIZED)
  assert.equal(view.recognized, false)
  assert.equal(view.hasSnapshot, true)
  assert.equal(view.tone, 'danger')
  assert.match(view.title, /无法识别/)
  assert.equal(view.qaReady, false, '结构无法识别时同样不得显示为就绪')
  assert.equal(looksLikeOllamaSnapshot({ error: 'x' }), false)
  assert.equal(looksLikeOllamaSnapshot([]), false)
  assert.equal(looksLikeOllamaSnapshot({ config: {} }), true)
})

test('不自行推断 Q&A READY：所有字段都"看起来正常"但后端 qa.ready=false 时仍为未就绪', () => {
  const snapshot = readySnapshot({
    qa: {
      ready: false,
      showOk: true,
      showSupported: true,
      reason: '预检查未通过',
      runtimeModel: 'qwen2.5:7b',
      runtimeMatchesConfig: true,
      checks: [{ name: 'show', ok: true, detail: 'ok' }],
      note: null
    }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.qaReady, false, '后端 qa.ready=false 时前端必须显示未就绪')
  assert.equal(view.qaLabel, 'Q&A 未就绪')
  assert.notEqual(view.kind, OLLAMA_VIEW_KIND.READY)
})

test('不自行推断 Q&A READY：后端 qa.ready=true 时前端直接采用（不再叠加条件）', () => {
  const snapshot = readySnapshot({
    // 即便这里构造出"看起来矛盾"的字段，也不改变后端结论
    models: { listAvailable: true, count: 2, installed: ['qwen2.5:7b'], configuredModelExists: true }
  })
  const view = describeOllamaSnapshot(snapshot)
  assert.equal(view.qaReady, true)
  assert.equal(view.kind, OLLAMA_VIEW_KIND.READY)
})

test('canSwitchModel：仅当列表可读且目标在列表中才允许提交', () => {
  const snapshot = readySnapshot()
  assert.equal(canSwitchModel(snapshot, 'deepseek-r1:7b'), true)
  assert.equal(canSwitchModel(snapshot, 'not-installed:latest'), false)
  assert.equal(canSwitchModel(snapshot, '   '), false)
  assert.equal(canSwitchModel(snapshot, null), false)
  assert.equal(
    canSwitchModel({ models: { listAvailable: false, installed: null } }, 'qwen2.5:7b'),
    false
  )
  assert.equal(canSwitchModel(null, 'qwen2.5:7b'), false)
})
