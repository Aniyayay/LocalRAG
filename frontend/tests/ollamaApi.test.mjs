/**
 * PHASE 6-D-3：Ollama API 封装与错误归一化测试（`api/ollama.js` + `api/http.js`）。
 *
 * 通过替换 `globalThis.fetch` 模拟后端，不发起任何真实网络请求。
 */
import test from 'node:test'
import assert from 'node:assert/strict'

import { ApiError, http } from '../src/api/http.js'
import {
  OLLAMA_ENDPOINTS,
  OLLAMA_ERROR_TEXT,
  SWITCH_TIMEOUT,
  STATUS_TIMEOUT,
  describeOllamaError,
  getOllamaStatus,
  putOllamaModel
} from '../src/api/ollama.js'

const realFetch = globalThis.fetch

/** 构造一个最小的 Response 替身（`http.js` 只用到 ok/status/headers.get/text）。 */
function jsonResponse(status, body) {
  const text = body === undefined ? '' : JSON.stringify(body)
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: { get: (name) => (name.toLowerCase() === 'content-type' ? 'application/json' : null) },
    text: async () => text
  }
}

/** 安装 fetch 桩：记录调用并按 handler 返回。 */
function installFetch(handler) {
  const calls = []
  globalThis.fetch = async (url, init) => {
    calls.push({ url, init })
    return handler({ url, init, calls })
  }
  return calls
}

function restoreFetch() {
  globalThis.fetch = realFetch
}

// ---------------------------------------------------------------------------
// 端点与请求形状
// ---------------------------------------------------------------------------

test('端点常量与后端路由一致', () => {
  assert.equal(OLLAMA_ENDPOINTS.status, '/api/ollama/status')
  assert.equal(OLLAMA_ENDPOINTS.model, '/api/ollama/model')
  // PHASE 6-D-3 给 http 封装补了 put 方法（此前只有 get/post/del）
  assert.equal(typeof http.put, 'function')
})

test('getOllamaStatus：GET /api/ollama/status 并返回解析后的 JSON', async () => {
  const calls = installFetch(() => jsonResponse(200, { qa: { ready: true } }))
  try {
    const data = await getOllamaStatus()
    assert.equal(data.qa.ready, true)
    assert.equal(calls.length, 1)
    assert.equal(calls[0].url, '/api/ollama/status')
    assert.equal(calls[0].init.method, 'GET')
  } finally {
    restoreFetch()
  }
})

test('putOllamaModel：PUT /api/ollama/model，请求体为 {"model": "..."}', async () => {
  const calls = installFetch(() =>
    jsonResponse(200, { model: 'deepseek-r1:7b', previousModel: 'qwen2.5:7b', verified: true })
  )
  try {
    const result = await putOllamaModel('deepseek-r1:7b')
    assert.equal(result.model, 'deepseek-r1:7b')
    assert.equal(calls.length, 1)
    assert.equal(calls[0].url, '/api/ollama/model')
    assert.equal(calls[0].init.method, 'PUT')
    assert.deepEqual(JSON.parse(calls[0].init.body), { model: 'deepseek-r1:7b' })
    assert.equal(calls[0].init.headers['Content-Type'], 'application/json')
  } finally {
    restoreFetch()
  }
})

test('切换请求使用更长超时（覆盖 Python 侧 tags+show 校验耗时）', () => {
  assert.equal(SWITCH_TIMEOUT, 60000)
  assert.equal(STATUS_TIMEOUT, 15000)
  assert.ok(SWITCH_TIMEOUT > STATUS_TIMEOUT)
})

// ---------------------------------------------------------------------------
// 错误归一化
// ---------------------------------------------------------------------------

test('后端 6 个 Ollama 错误码都能归一为可读文案，且只有 CONSISTENCY_BROKEN 是 severe', async () => {
  const cases = [
    { status: 400, code: 'VALIDATION_ERROR', severe: false },
    { status: 409, code: 'SWITCH_BUSY', severe: false },
    { status: 422, code: 'MODEL_NOT_INSTALLED', severe: false },
    { status: 503, code: 'OLLAMA_UNAVAILABLE', severe: false },
    { status: 500, code: 'CONFIG_PERSIST_FAILED', severe: false, rolledBack: true },
    { status: 500, code: 'CONSISTENCY_BROKEN', severe: true, rolledBack: false }
  ]
  for (const expected of cases) {
    const calls = installFetch(() =>
      jsonResponse(expected.status, {
        error: expected.code,
        message: `后端说明：${expected.code}`,
        ...(expected.rolledBack === undefined ? {} : { rolledBack: expected.rolledBack })
      })
    )
    try {
      let captured = null
      try {
        await putOllamaModel('m:1')
      } catch (error) {
        captured = error
      }
      assert.ok(captured instanceof ApiError, `${expected.code} 应抛 ApiError`)
      assert.equal(captured.code, expected.code)
      const described = describeOllamaError(captured)
      assert.equal(described.code, expected.code)
      assert.equal(described.severe, expected.severe, `${expected.code} 的 severe 标记`)
      assert.equal(described.retriable, !expected.severe)
      assert.ok(described.title.length > 0)
      assert.ok(described.detail.includes(expected.code))
      if (expected.rolledBack !== undefined) {
        assert.equal(captured.data.rolledBack, expected.rolledBack, '页面可读取 rolledBack 证据')
      }
      assert.equal(calls.length, 1)
    } finally {
      restoreFetch()
    }
  }
})

test('错误码表不含未知键，且每个键都有 title/detail/severe', () => {
  const keys = Object.keys(OLLAMA_ERROR_TEXT).sort()
  assert.deepEqual(keys, [
    'CONFIG_PERSIST_FAILED',
    'CONSISTENCY_BROKEN',
    'MODEL_NOT_INSTALLED',
    'OLLAMA_UNAVAILABLE',
    'SWITCH_BUSY',
    'VALIDATION_ERROR'
  ])
  for (const key of keys) {
    const entry = OLLAMA_ERROR_TEXT[key]
    assert.equal(typeof entry.title, 'string')
    assert.equal(typeof entry.detail, 'string')
    assert.equal(typeof entry.severe, 'boolean')
  }
})

test('网络不可达：归为 NETWORK，提示检查后端', async () => {
  installFetch(() => Promise.reject(new TypeError('Failed to fetch')))
  try {
    let captured = null
    try {
      await getOllamaStatus()
    } catch (error) {
      captured = error
    }
    assert.ok(captured instanceof ApiError)
    assert.equal(captured.kind, 'network')
    const described = describeOllamaError(captured)
    assert.equal(described.code, 'NETWORK')
    assert.equal(described.severe, false)
    assert.match(described.title, /无法连接后端服务/)
  } finally {
    restoreFetch()
  }
})

test('请求超时：归为 TIMEOUT（可重试，非严重）', async () => {
  globalThis.fetch = (url, init) =>
    new Promise((_resolve, reject) => {
      init.signal.addEventListener('abort', () => {
        const error = new Error('aborted')
        error.name = 'AbortError'
        reject(error)
      })
    })
  try {
    let captured = null
    try {
      await getOllamaStatus({ timeout: 10 })
    } catch (error) {
      captured = error
    }
    assert.ok(captured instanceof ApiError)
    assert.equal(captured.kind, 'timeout')
    const described = describeOllamaError(captured)
    assert.equal(described.code, 'TIMEOUT')
    assert.equal(described.severe, false)
  } finally {
    restoreFetch()
  }
})

test('外部取消：归为 ABORTED', async () => {
  installFetch(() => jsonResponse(200, { ok: true }))
  try {
    const controller = new AbortController()
    controller.abort()
    let captured = null
    try {
      await getOllamaStatus({ signal: controller.signal })
    } catch (error) {
      captured = error
    }
    assert.ok(captured instanceof ApiError)
    assert.equal(captured.kind, 'aborted')
    assert.equal(describeOllamaError(captured).code, 'ABORTED')
  } finally {
    restoreFetch()
  }
})

test('响应不是合法 JSON：归为 PARSE', async () => {
  globalThis.fetch = async () => ({
    ok: true,
    status: 200,
    headers: { get: () => 'application/json' },
    text: async () => 'not-a-json'
  })
  try {
    let captured = null
    try {
      await getOllamaStatus()
    } catch (error) {
      captured = error
    }
    assert.ok(captured instanceof ApiError)
    assert.equal(captured.kind, 'parse')
    assert.equal(describeOllamaError(captured).code, 'PARSE')
  } finally {
    restoreFetch()
  }
})

test('未知 HTTP 错误（无 error 码）：仍给出可读标题与状态码', () => {
  const error = new ApiError('请求失败（HTTP 502）', {
    kind: 'http',
    status: 502,
    code: null,
    path: '/api/ollama/status'
  })
  const described = describeOllamaError(error)
  assert.equal(described.code, null)
  assert.equal(described.severe, false)
  assert.match(described.detail, /HTTP 502/)
})

test('非 ApiError 的异常也能归一化（不抛二次错误）', () => {
  const described = describeOllamaError(new Error('随便什么错'))
  assert.equal(described.code, null)
  assert.equal(described.title, '操作失败')
  assert.match(described.detail, /随便什么错/)
  assert.equal(described.severe, false)
})
