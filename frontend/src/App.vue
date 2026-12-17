<script setup>
/**
 * 应用外壳（PHASE 5-A）。
 *
 * 职责范围（有意保持很薄，不放业务逻辑）：
 * - 顶栏：系统标题 + 服务状态指示灯 + 页面导航；
 * - 内容区：状态横幅（StatusBanner）+ 路由视图（当前两个占位页）；
 * - 生命周期：挂载时启动就绪状态轮询，卸载时停止。
 *
 * 业务页面分别在 PHASE 5-B（文档管理）与 PHASE 5-C（智能问答）实现，
 * 本文件不承担任何接口调用逻辑之外的东西。
 */
import { computed, onBeforeUnmount, onMounted } from 'vue'

import StatusBanner from '@/components/common/StatusBanner.vue'
import { READINESS_STATUS, useReadiness } from '@/composables/useReadiness'

const { state, start, stop } = useReadiness()

const statusMeta = computed(() => {
  switch (state.status) {
    case READINESS_STATUS.READY:
      return { type: 'success', text: '服务已就绪' }
    case READINESS_STATUS.DEGRADED:
      return { type: 'warning', text: '服务已降级' }
    case READINESS_STATUS.NOT_READY:
      return { type: 'warning', text: '服务未就绪' }
    case READINESS_STATUS.OFFLINE:
      return { type: 'danger', text: '后端未连接' }
    default:
      return { type: 'info', text: '状态检测中' }
  }
})

const navItems = [
  { path: '/documents', label: '文档管理' },
  { path: '/chat', label: '智能问答' },
  // PHASE 6-D-3：Ollama 状态与模型设置页
  { path: '/settings', label: '系统设置' }
]

onMounted(start)
onBeforeUnmount(stop)
</script>

<template>
  <div class="app-shell">
    <header class="app-header">
      <div class="app-header__inner">
        <div class="app-brand">
          <span class="app-brand__mark">RAG</span>
          <div class="app-brand__text">
            <h1 class="app-brand__title">本地知识库智能问答系统</h1>
            <p class="app-brand__subtitle">基于检索增强生成 · 本地私有部署</p>
          </div>
        </div>

        <nav class="app-nav" aria-label="主导航">
          <router-link
            v-for="item in navItems"
            :key="item.path"
            :to="item.path"
            class="app-nav__link"
            active-class="is-active"
          >
            {{ item.label }}
          </router-link>
        </nav>

        <div class="app-status">
          <span class="app-status__dot" :class="`app-status__dot--${statusMeta.type}`" />
          <span class="app-status__text">{{ statusMeta.text }}</span>
        </div>
      </div>
    </header>

    <main class="app-main">
      <div class="app-main__inner">
        <StatusBanner />
        <router-view v-slot="{ Component }">
          <component :is="Component" />
        </router-view>
      </div>
    </main>

    <footer class="app-footer">
      <span>PHASE 5-A · 前端工程骨架与联调通道</span>
      <span class="app-footer__hint">浏览器只访问同源 /api，经 Vite 代理转发到 Java 8080</span>
    </footer>
  </div>
</template>

<style scoped>
.app-shell {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
}

.app-header {
  background: #ffffff;
  border-bottom: 1px solid #e5e7eb;
  position: sticky;
  top: 0;
  z-index: 10;
}

.app-header__inner {
  max-width: 1180px;
  margin: 0 auto;
  padding: 12px 24px;
  display: flex;
  align-items: center;
  gap: 24px;
  flex-wrap: wrap;
}

.app-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.app-brand__mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: #1f6feb;
  color: #ffffff;
  font-size: 13px;
  font-weight: 700;
  letter-spacing: 0.5px;
  flex: none;
}

.app-brand__text {
  min-width: 0;
}

.app-brand__title {
  margin: 0;
  font-size: 17px;
  font-weight: 600;
  color: #111827;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.app-brand__subtitle {
  margin: 2px 0 0;
  font-size: 12px;
  color: #6b7280;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.app-nav {
  display: flex;
  gap: 4px;
  margin-left: auto;
}

.app-nav__link {
  padding: 8px 16px;
  border-radius: 8px;
  font-size: 14px;
  color: #374151;
  text-decoration: none;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.app-nav__link:hover {
  background: #f3f4f6;
  color: #111827;
}

.app-nav__link.is-active {
  background: #eff6ff;
  color: #1f6feb;
  font-weight: 600;
}

.app-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: #4b5563;
  flex: none;
}

.app-status__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #9ca3af;
}

.app-status__dot--success {
  background: #16a34a;
}

.app-status__dot--warning {
  background: #d97706;
}

.app-status__dot--danger {
  background: #dc2626;
}

.app-status__dot--info {
  background: #9ca3af;
}

.app-main {
  flex: 1;
  padding: 24px 0 32px;
}

.app-main__inner {
  max-width: 1180px;
  margin: 0 auto;
  padding: 0 24px;
}

.app-footer {
  border-top: 1px solid #e5e7eb;
  background: #ffffff;
  padding: 12px 24px;
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  justify-content: space-between;
  font-size: 12px;
  color: #9ca3af;
}

@media (max-width: 900px) {
  .app-header__inner {
    gap: 12px;
  }

  .app-nav {
    order: 3;
    width: 100%;
    margin-left: 0;
  }

  .app-brand__title {
    font-size: 15px;
  }

  .app-brand__subtitle {
    display: none;
  }
}

@media (max-width: 560px) {
  .app-header__inner,
  .app-main__inner {
    padding-left: 16px;
    padding-right: 16px;
  }

  .app-status__text {
    display: none;
  }
}
</style>
