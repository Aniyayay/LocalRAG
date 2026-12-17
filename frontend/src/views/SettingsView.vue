<script setup>
/**
 * 系统设置页（PHASE 6-D-3）。
 *
 * 职责：
 * - 本页是**唯一**持有 Ollama 状态轮询的组件（30 秒固定间隔，见 `useOllamaStatus`）；
 * - 把后端 `GET /api/ollama/status` 的快照交给两个子卡片展示，把用户操作转成
 *   `refresh` / `submitModel` 调用；
 * - 子卡片只接收 props 并抛出事件，不各自发起请求、不各自建立轮询。
 *
 * 严格约束：
 * - 不推断 Q&A READY（只用后端 `qa.ready`）；
 * - 不自动下载/删除/拉取模型，不改 Ollama 配置；
 * - 当前配置模型不在已安装列表时只提示缺失，不自动替换。
 */
import { computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'

import OllamaQaReadinessCard from '@/components/settings/OllamaQaReadinessCard.vue'
import OllamaStatusCard from '@/components/settings/OllamaStatusCard.vue'
import { describeOllamaSnapshot } from '@/composables/ollamaStatusView'
import { REFRESH_REASON } from '@/composables/ollamaStatusController'
import { useOllamaStatus } from '@/composables/useOllamaStatus'

const { state, pollIntervalMs, start, refresh, submitModel } = useOllamaStatus()

/** 后端快照 → 展示模型（纯函数，不推断就绪）。 */
const view = computed(() => describeOllamaSnapshot(state.snapshot))

const pollSeconds = Math.round(pollIntervalMs / 1000)

onMounted(() => {
  // 立即请求一次，并开始 30 秒轮询；离开本页时由 composable 的 onUnmounted 清理
  start()
})

async function onRefresh() {
  await refresh({ reason: REFRESH_REASON.MANUAL })
}

async function onSubmit(model) {
  const result = await submitModel(model)
  if (result.ok) {
    ElMessage.success(`已切换到模型 ${result.result?.model ?? model}`)
  } else if (result.reason === 'BUSY') {
    ElMessage.warning('上一个切换请求仍在处理中，请稍候')
  } else if (result.error) {
    // 严重错误（例如 CONSISTENCY_BROKEN）用更醒目的提示，绝不显示为"切换成功"
    if (result.error.severe) {
      ElMessage.error(`${result.error.title}：${result.error.detail}`)
    } else {
      ElMessage.warning(`${result.error.title}：${result.error.detail}`)
    }
  }
}
</script>

<template>
  <section class="settings-page">
    <header class="settings-page__header">
      <div>
        <h2 class="settings-page__title">系统设置</h2>
        <p class="settings-page__desc">
          查看 Ollama 服务状态与已安装模型，选择并切换当前使用的模型，并确认智能问答是否就绪。
          <span class="settings-page__note">
            本页每 {{ pollSeconds }} 秒自动刷新一次状态；切到后台会暂停，回到前台立即刷新。
          </span>
        </p>
      </div>
      <div class="settings-page__meta">
        <el-tag size="small" effect="plain" :type="view.qaReady ? 'success' : 'danger'">
          {{ view.qaLabel }}
        </el-tag>
        <el-tag size="small" effect="plain" type="info">{{ pollSeconds }} 秒轮询</el-tag>
      </div>
    </header>

    <OllamaStatusCard
      class="settings-page__card"
      :view="view"
      :status="state"
      @refresh="onRefresh"
      @submit="onSubmit"
    />

    <OllamaQaReadinessCard class="settings-page__card" :view="view" :status="state" />
  </section>
</template>

<style scoped>
.settings-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.settings-page__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.settings-page__title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  color: #111827;
}

.settings-page__desc {
  margin: 6px 0 0;
  font-size: 13px;
  color: #6b7280;
  max-width: 780px;
}

.settings-page__note {
  color: #9ca3af;
}

.settings-page__meta {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.settings-page__card {
  width: 100%;
}
</style>
