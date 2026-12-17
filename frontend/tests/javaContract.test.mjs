/**
 * PHASE 6-D-3：前后端契约静态交叉校验。
 *
 * 目的：不启动任何后端进程，也能保证"前端读的字段名 / 错误码 / 路由"与 Java 实现一致。
 * 做法：直接读取 Java 源码（`OllamaStatusSnapshot.java`、`OllamaExceptionHandler.java`、
 * `OllamaController.java`），解析出 record 组件名、错误码与路由，再与前端代码使用的集合比对。
 *
 * 这是一层**静态**校验（不是运行时联调）：只要 Java 侧改了字段名或错误码，这里就会失败。
 */
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import { OLLAMA_ENDPOINTS, OLLAMA_ERROR_TEXT } from '../src/api/ollama.js'

const here = path.dirname(fileURLToPath(import.meta.url))
const javaRoot = path.resolve(here, '../../java-backend/src/main/java/com/localrag')

function readJava(relative) {
  return readFileSync(path.join(javaRoot, relative), 'utf8')
}

/**
 * 从 Java 源码里解析所有 `public record X(...)` 的组件名。
 *
 * @param {string} source Java 源码
 * @returns {Record<string, string[]>} record 名 → 组件名数组
 */
function parseRecords(source) {
  const result = {}
  const pattern = /public record (\w+)\s*\(/g
  let match
  while ((match = pattern.exec(source)) !== null) {
    const name = match[1]
    // 从 '(' 之后开始找配对的 ')'（record 组件里没有圆括号嵌套，简单计数即可）
    let depth = 1
    let index = pattern.lastIndex
    while (index < source.length && depth > 0) {
      const ch = source[index]
      if (ch === '(') depth += 1
      else if (ch === ')') depth -= 1
      index += 1
    }
    const body = source.slice(pattern.lastIndex, index - 1)
    const components = []
    // 按顶层逗号切分（泛型参数里可能出现逗号，这里用尖括号深度保护）
    let current = ''
    let angle = 0
    for (const ch of body) {
      if (ch === '<') angle += 1
      if (ch === '>') angle -= 1
      if (ch === ',' && angle === 0) {
        components.push(current)
        current = ''
      } else {
        current += ch
      }
    }
    if (current.trim()) components.push(current)
    result[name] = components
      .map((part) => {
        const cleaned = part.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '').trim()
        const names = cleaned.match(/[A-Za-z_][A-Za-z0-9_]*/g) || []
        return names.length ? names[names.length - 1] : ''
      })
      .filter(Boolean)
  }
  return result
}

const snapshotSource = readJava('service/OllamaStatusSnapshot.java')
const records = parseRecords(snapshotSource)

// ---------------------------------------------------------------------------
// 1. 字段名交叉校验
// ---------------------------------------------------------------------------

test('OllamaStatusSnapshot 的顶层与嵌套 record 都能被解析出来', () => {
  assert.deepEqual(Object.keys(records).sort(), [
    'CheckView',
    'ConfigView',
    'ConnectionView',
    'ConsistencyView',
    'ModelsView',
    'OllamaStatusSnapshot',
    'QaView'
  ])
})

test('前端读取的每个字段都真实存在于 Java record 中', () => {
  const expected = {
    OllamaStatusSnapshot: ['config', 'connection', 'models', 'qa', 'consistency', 'checkedAt'],
    ConfigView: [
      'baseUrl',
      'model',
      'proxyMode',
      'proxySource',
      'baseUrlSource',
      'modelSource',
      'configPath',
      'fileExists',
      'valid',
      'errors',
      'warnings'
    ],
    ConnectionView: ['pythonAvailable', 'reachable', 'state', 'version', 'reason', 'errorKind'],
    ModelsView: ['listAvailable', 'count', 'installed', 'configuredModelExists'],
    QaView: [
      'ready',
      'showOk',
      'showSupported',
      'reason',
      'runtimeModel',
      'runtimeMatchesConfig',
      'checks',
      'note'
    ],
    ConsistencyView: [
      'configuredModel',
      'runtimeModel',
      'consistent',
      'syncState',
      'syncError',
      'switchPending',
      'consistencyBroken',
      'consistencyError'
    ],
    CheckView: ['name', 'ok', 'detail']
  }

  for (const [recordName, fields] of Object.entries(expected)) {
    const actual = records[recordName] || []
    for (const field of fields) {
      assert.ok(
        actual.includes(field),
        `${recordName} 缺少前端依赖的字段 ${field}（实际：${actual.join(', ')}）`
      )
    }
  }
})

test('前端也用到了 ModelSwitchResult 的证据字段', () => {
  const source = readJava('service/OllamaModelSwitchService.java')
  const switchRecords = parseRecords(source)
  const fields = switchRecords.ModelSwitchResult || []
  for (const field of [
    'model',
    'previousModel',
    'runtimeModel',
    'runtimeObservedBy',
    'persistedModel',
    'persisted',
    'verified',
    'configPath'
  ]) {
    assert.ok(fields.includes(field), `ModelSwitchResult 缺少字段 ${field}`)
  }
})

// ---------------------------------------------------------------------------
// 2. 错误码交叉校验
// ---------------------------------------------------------------------------

test('前端错误码表里的每个 code 都在 Java 异常处理器里真实存在', () => {
  const source = readJava('controller/OllamaExceptionHandler.java')
  for (const code of Object.keys(OLLAMA_ERROR_TEXT)) {
    assert.ok(
      source.includes(`"${code}"`),
      `OllamaExceptionHandler 中找不到错误码 ${code}，前端文案表与后端不一致`
    )
  }
})

test('严重错误 CONSISTENCY_BROKEN 在后端返回体里带 rolledBack=false', () => {
  const source = readJava('controller/OllamaExceptionHandler.java')
  assert.ok(source.includes('"CONSISTENCY_BROKEN"'))
  assert.ok(source.includes('body.put("rolledBack", false)'))
  assert.ok(source.includes('body.put("rolledBack", ex.isRolledBack())'))
})

test('错误响应体字段为 error / message（与 http.js 的解析一致）', () => {
  const source = readJava('controller/OllamaExceptionHandler.java')
  assert.ok(source.includes('body.put("error", code)'))
  assert.ok(source.includes('body.put("message", message)'))
})

// ---------------------------------------------------------------------------
// 3. 路由交叉校验
// ---------------------------------------------------------------------------

test('后端 Controller 路由与前端端点常量一致', () => {
  const source = readJava('controller/OllamaController.java')
  assert.ok(source.includes('@RequestMapping("/api/ollama")'), '后端缺少 /api/ollama 根路径')
  assert.ok(source.includes('@GetMapping("/status")'), '后端缺少 GET /api/ollama/status')
  assert.ok(source.includes('@PutMapping("/model")'), '后端缺少 PUT /api/ollama/model')
  assert.equal(OLLAMA_ENDPOINTS.status, '/api/ollama/status')
  assert.equal(OLLAMA_ENDPOINTS.model, '/api/ollama/model')
})

// ---------------------------------------------------------------------------
// 4. 前端路由与导航
// ---------------------------------------------------------------------------

test('路由表包含 /settings，且导航含"系统设置"入口', () => {
  const router = readFileSync(path.resolve(here, '../src/router/index.js'), 'utf8')
  assert.ok(router.includes("path: '/settings'"), '路由表缺少 /settings')
  assert.ok(router.includes("title: '系统设置'"), '/settings 缺少页面标题')

  const app = readFileSync(path.resolve(here, '../src/App.vue'), 'utf8')
  assert.ok(app.includes("path: '/settings'"), '主导航缺少 /settings 入口')
  assert.ok(app.includes("label: '系统设置'"), '主导航缺少"系统设置"标签')

  // 既有页面不得被改动
  assert.ok(router.includes("path: '/documents'"), '文档管理路由被破坏')
  assert.ok(router.includes("path: '/chat'"), '问答路由被破坏')
})
