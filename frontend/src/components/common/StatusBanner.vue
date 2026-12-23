<script setup>
/**
 * 服务状态横幅（PHASE 5-A）。
 *
 * 只负责“把 useReadiness 的状态讲清楚”，不含业务逻辑：
 * - OFFLINE   ：后端未启动/不可达（红），提示启动顺序与端口；
 * - NOT_READY ：后端已启动但启动恢复未完成/失败（黄），展示后端给出的 reason；
 * - DEGRADED  ：可用但存在非阻断问题（黄）；
 * - READY     ：不渲染（避免占用版面）。
 */
import { computed } from 'vue'

import { READINESS_STATUS, useReadiness } from '@/composables/useReadiness'

const { state, refresh } = useReadiness()

const visible = computed(() => state.status !== READINESS_STATUS.READY)

const alertType = computed(() =>
  state.status === READINESS_STATUS.OFFLINE ? 'error' : 'warning'
)

const title = computed(() => {
  switch (state.status) {
    case READINESS_STATUS.OFFLINE:
      return '无法连接后端服务'
    case READINESS_STATUS.NOT_READY:
      return '服务尚未就绪'
    case READINESS_STATUS.DEGRADED:
      return '服务已降级运行'
    default:
      return '正在检测服务状态'
  }
})

const description = computed(() => {
  const parts = []
  if (state.status === READINESS_STATUS.OFFLINE) {
    parts.push('请确认 Java 后端已在 127.0.0.1:8080 启动（本页面通过 Vite 代理访问 /api）。')
  } else if (state.reason) {
    parts.push(`原因：${state.reason}`)
  }
  if (state.status === READINESS_STATUS.NOT_READY) {
    parts.push('页面每 3 秒自动重试，恢复后提示会自动消失。')
  }
  if (state.index?.indexError) {
    parts.push(`内部 AI 服务：${state.index.indexError}`)
  }
  if (state.ollama && state.ollama.reachable === false) {
    parts.push('本地模型（Ollama）当前不可达，问答请求可能失败。')
  }
  return parts.join(' ')
})

const pollHint = computed(() => {
  if (state.status === READINESS_STATUS.NOT_READY) return '3 秒轮询中'
  if (state.status === READINESS_STATUS.OFFLINE) return '5 秒重试中'
  return '30 秒探测'
})
</script>

<template>
  <el-alert
    v-if="visible"
    class="status-banner"
    :type="alertType"
    :title="title"
    :closable="false"
    show-icon
  >
    <template #default>
      <div class="status-banner__body">
        <span class="status-banner__reason">{{ description }}</span>
        <span class="status-banner__actions">
          <el-tag size="small" type="info" effect="plain">{{ pollHint }}</el-tag>
          <el-button size="small" :loading="state.checking" @click="refresh">重新检测</el-button>
        </span>
      </div>
    </template>
  </el-alert>
</template>

<style scoped>
.status-banner {
  margin-bottom: 16px;
}

.status-banner__body {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  align-items: center;
  justify-content: space-between;
  margin-top: 4px;
}

.status-banner__reason {
  flex: 1 1 320px;
  line-height: 1.6;
  word-break: break-word;
}

.status-banner__actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
</style>
