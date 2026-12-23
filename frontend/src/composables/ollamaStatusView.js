/**
 * Ollama 状态的"展示层映射"（PHASE 6-D-3，纯函数、无依赖、无副作用）。
 *
 * 分工（**重要**）：
 * - **后端是唯一判断依据**：`qa.ready` 的值原样展示，本模块**不**根据 `models` 或
 *   `/api/tags` 成功等字段自行推断"是否就绪"；
 * - 本模块只做"把后端字段翻译成人类可读的分组标签与文案"，便于页面按场景展示
 *   （服务不可达 / 模型列表读取失败 / 当前模型不存在 / 预检查失败 / 配置与运行时不一致 / 完整就绪）。
 *
 * 由于不依赖 Vue、不导入任何模块，可直接用 Node 内置测试运行器做单元测试。
 */

/** 展示分组（仅用于选择文案与配色，不参与就绪判定）。 */
export const OLLAMA_VIEW_KIND = Object.freeze({
  READY: 'READY',
  CONSISTENCY_BROKEN: 'CONSISTENCY_BROKEN',
  CONFIG_INVALID: 'CONFIG_INVALID',
  PYTHON_DOWN: 'PYTHON_DOWN',
  UNREACHABLE: 'UNREACHABLE',
  MODELS_UNAVAILABLE: 'MODELS_UNAVAILABLE',
  MODEL_MISSING: 'MODEL_MISSING',
  INCONSISTENT: 'INCONSISTENT',
  PRECHECK_FAILED: 'PRECHECK_FAILED',
  UNKNOWN: 'UNKNOWN',
  UNRECOGNIZED: 'UNRECOGNIZED'
})

const KIND_TEXT = Object.freeze({
  READY: {
    tone: 'success',
    title: '问答功能可用',
    summary: 'Ollama 可连接，模型列表已读取，当前模型存在且 /api/show 预检查通过。'
  },
  CONSISTENCY_BROKEN: {
    tone: 'danger',
    title: '运行时与配置无法恢复一致',
    summary: '上一次模型切换失败且回滚失败；后端已把问答判定为不可用，请检查 Ollama 与配置文件。'
  },
  CONFIG_INVALID: {
    tone: 'danger',
    title: 'Ollama 配置存在非法项',
    summary: '配置非法时后端不会发起任何 Ollama 请求，问答不可用；请修正配置后重新检测。'
  },
  PYTHON_DOWN: {
    tone: 'danger',
    title: '内部 AI 服务不可用',
    summary: '无法连接 Python 内部服务，因此拿不到 Ollama 状态；文档管理不受影响。'
  },
  UNREACHABLE: {
    tone: 'warning',
    title: 'Ollama 当前不可达',
    summary: '无法连接 Ollama 服务，智能问答不可用；文档管理仍可正常使用。'
  },
  MODELS_UNAVAILABLE: {
    tone: 'warning',
    title: '模型列表读取失败',
    summary: 'Ollama 可连接，但 /api/tags 读取失败，因此无法确认当前模型是否存在。'
  },
  MODEL_MISSING: {
    tone: 'warning',
    title: '当前配置的模型不在已安装列表中',
    summary: '本应用不会自动下载模型；请安装该模型，或从已安装列表中选择其他模型。'
  },
  INCONSISTENT: {
    tone: 'warning',
    title: '运行时模型与配置模型不一致',
    summary: '持久化配置与 Python 运行时使用的模型不同，问答暂不可用；可重新选择模型修复。'
  },
  PRECHECK_FAILED: {
    tone: 'warning',
    title: '模型预检查未通过',
    summary: '/api/show 未能读取模型信息，或预检查四项未全部通过。'
  },
  UNKNOWN: {
    tone: 'info',
    title: '尚未获取到 Ollama 状态',
    summary: '点击"重新检测"获取当前状态。'
  },
  UNRECOGNIZED: {
    tone: 'danger',
    title: '状态响应结构无法识别',
    summary: '后端返回的内容缺少本页需要的字段（可能是代理错误页或版本不匹配），请检查后端与代理。'
  }
})

/** 快照至少要有这几个区块之一，才认为是后端的 Ollama 状态响应。 */
const SNAPSHOT_BLOCKS = ['config', 'connection', 'models', 'qa', 'consistency']

/**
 * 判断一个对象是否像后端的 Ollama 状态响应。
 *
 * 用途：当后端/代理返回了"能解析成 JSON 但不是状态响应"的内容（例如错误页 JSON）时，
 * 页面应显示"结构无法识别"，而**不是**误报成"预检查未通过"。
 *
 * @param {unknown} snapshot
 * @returns {boolean}
 */
export function looksLikeOllamaSnapshot(snapshot) {
  if (!snapshot || typeof snapshot !== 'object' || Array.isArray(snapshot)) return false
  return SNAPSHOT_BLOCKS.some((key) => snapshot[key] && typeof snapshot[key] === 'object')
}

/**
 * 根据后端快照推导"展示分组"。
 *
 * 判定顺序与 Java `OllamaStatusService.firstBlockingReason` 保持一致：
 * 配置合法 → 无一致性异常 → Python 可用 → Ollama 可达 → 模型列表可读 → 配置模型存在 →
 * 运行时一致 → show 通过 → 就绪。
 *
 * @param {object|null|undefined} snapshot 后端 `OllamaStatusSnapshot`
 * @returns {string} `OLLAMA_VIEW_KIND` 之一
 */
export function resolveOllamaKind(snapshot) {
  if (!snapshot || typeof snapshot !== 'object') return OLLAMA_VIEW_KIND.UNKNOWN
  if (!looksLikeOllamaSnapshot(snapshot)) return OLLAMA_VIEW_KIND.UNRECOGNIZED

  const config = snapshot.config || {}
  const connection = snapshot.connection || {}
  const models = snapshot.models || {}
  const qa = snapshot.qa || {}
  const consistency = snapshot.consistency || {}

  // 后端明确给出就绪时，直接采用（不叠加任何前端推断）
  if (qa.ready === true) return OLLAMA_VIEW_KIND.READY

  if (config.valid === false) return OLLAMA_VIEW_KIND.CONFIG_INVALID
  if (consistency.consistencyBroken === true) return OLLAMA_VIEW_KIND.CONSISTENCY_BROKEN
  if (connection.pythonAvailable === false) return OLLAMA_VIEW_KIND.PYTHON_DOWN
  if (connection.reachable === false) return OLLAMA_VIEW_KIND.UNREACHABLE
  if (models.listAvailable === false) return OLLAMA_VIEW_KIND.MODELS_UNAVAILABLE
  if (models.configuredModelExists === false) return OLLAMA_VIEW_KIND.MODEL_MISSING
  if (qa.runtimeMatchesConfig === false) return OLLAMA_VIEW_KIND.INCONSISTENT
  if (qa.showOk === false) return OLLAMA_VIEW_KIND.PRECHECK_FAILED
  return OLLAMA_VIEW_KIND.PRECHECK_FAILED
}

/** 连接状态文字（不可达时带上后端的 state 与原因）。 */
function buildConnectionLabel(connection) {
  if (connection.pythonAvailable === false) return '内部 AI 服务不可用'
  if (connection.reachable === true) {
    const version = connection.version ? `v${connection.version}` : '版本未知'
    return `已连接 · ${version}`
  }
  const state = connection.state || 'UNKNOWN'
  return `未连接（${state}）`
}

/** 模型列表文字：区分"读取失败"与"读取成功但为空"。 */
function buildModelsLabel(models) {
  if (models.listAvailable !== true) return '模型列表读取失败'
  const count = Number.isInteger(models.count) ? models.count : 0
  if (count === 0) return '已连接，但没有任何可用模型'
  return `${count} 个已安装模型`
}

/** 当前配置模型的存在性文字。 */
function buildConfiguredModelLabel(models, config) {
  if (models.configuredModelExists === true) return '已安装'
  if (models.configuredModelExists === false) return '不在已安装列表中'
  return '未知（模型列表未读取）'
}

/**
 * 把后端快照映射成页面展示对象。
 *
 * @param {object|null|undefined} snapshot 后端响应
 * @returns {object} 展示对象（不含任何推断出的"就绪"结论）
 */
export function describeOllamaSnapshot(snapshot) {
  const s = snapshot && typeof snapshot === 'object' ? snapshot : null
  const recognized = s !== null && looksLikeOllamaSnapshot(s)
  const config = (s && s.config) || {}
  const connection = (s && s.connection) || {}
  const models = (s && s.models) || {}
  const qa = (s && s.qa) || {}
  const consistency = (s && s.consistency) || {}

  const kind = resolveOllamaKind(s)
  const text = KIND_TEXT[kind] || KIND_TEXT.UNKNOWN

  const installed = Array.isArray(models.installed) ? models.installed : []

  return {
    hasSnapshot: Boolean(s),
    recognized,
    kind,
    tone: text.tone,
    title: text.title,
    summary: text.summary,
    /** 后端给出的阻断原因（原样展示，前端不加工） */
    reason: qa.reason || null,
    /** 后端给出的 Q&A READY（唯一判断依据） */
    qaReady: qa.ready === true,
    qaLabel: qa.ready === true ? 'Q&A 就绪' : 'Q&A 未就绪',
    checks: Array.isArray(qa.checks) ? qa.checks : [],
    showOk: qa.showOk,
    showSupported: qa.showSupported,
    precheckNote: qa.note || null,
    connection: {
      label: buildConnectionLabel(connection),
      reachable: connection.reachable === true,
      pythonAvailable: connection.pythonAvailable !== false,
      state: connection.state || 'UNKNOWN',
      version: connection.version || null,
      reason: connection.reason || null,
      errorKind: connection.errorKind || null
    },
    models: {
      label: buildModelsLabel(models),
      listAvailable: models.listAvailable === true,
      count: Number.isInteger(models.count) ? models.count : null,
      installed,
      httpMethods: ['GET /api/version', 'GET /api/tags', 'POST /api/show'],
      configuredModelExists: models.configuredModelExists
    },
    config: {
      baseUrl: config.baseUrl || null,
      model: config.model || null,
      modelLabel: buildConfiguredModelLabel(models, config),
      proxyMode: config.proxyMode || null,
      proxySource: config.proxySource || null,
      baseUrlSource: config.baseUrlSource || null,
      modelSource: config.modelSource || null,
      configPath: config.configPath || null,
      fileExists: config.fileExists === true,
      valid: config.valid !== false,
      errors: Array.isArray(config.errors) ? config.errors : [],
      warnings: Array.isArray(config.warnings) ? config.warnings : []
    },
    consistency: {
      configuredModel: consistency.configuredModel || config.model || null,
      runtimeModel: consistency.runtimeModel || qa.runtimeModel || null,
      consistent: consistency.consistent === true,
      syncState: consistency.syncState || null,
      syncError: consistency.syncError || null,
      switchPending: consistency.switchPending === true,
      consistencyBroken: consistency.consistencyBroken === true,
      consistencyError: consistency.consistencyError || null
    },
    checkedAt: s && s.checkedAt ? s.checkedAt : null
  }
}

/**
 * 判断"能否提交切换"：需要本次快照里模型列表可读，且目标模型在列表中。
 * 仅用于按钮可用性，不参与就绪判定。
 *
 * @param {object|null} snapshot 后端响应
 * @param {string} model 目标模型名
 * @returns {boolean}
 */
export function canSwitchModel(snapshot, model) {
  if (!snapshot || typeof snapshot !== 'object') return false
  const models = snapshot.models || {}
  if (models.listAvailable !== true) return false
  const installed = Array.isArray(models.installed) ? models.installed : []
  return typeof model === 'string' && model.trim() !== '' && installed.includes(model)
}
