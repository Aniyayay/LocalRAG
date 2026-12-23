import { createRouter, createWebHashHistory } from 'vue-router'

/**
 * 路由表（PHASE 5-A 只建立导航占位）。
 *
 * 使用 hash 模式的原因：
 * - PHASE 6 便携部署会把 dist 交给 Java 静态资源或简单静态服务器托管，
 *   hash 模式下刷新任意子页面都不会要求服务器提供 history 回退规则；
 * - 本阶段两个页面互不依赖，hash 足够。
 *
 * 本阶段两个视图均为占位页，业务实现分别在 PHASE 5-B（文档管理）与 PHASE 5-C（智能问答）。
 */
const routes = [
  { path: '/', redirect: '/documents' },
  {
    path: '/documents',
    name: 'documents',
    component: () => import('@/views/DocumentsView.vue'),
    meta: { title: '文档管理' }
  },
  {
    path: '/chat',
    name: 'chat',
    component: () => import('@/views/ChatView.vue'),
    meta: { title: '智能问答' }
  },
  {
    // PHASE 6-D-3：Ollama 状态与模型设置页（应用内唯一的 Ollama 状态轮询入口）
    path: '/settings',
    name: 'settings',
    component: () => import('@/views/SettingsView.vue'),
    meta: { title: '系统设置' }
  },
  { path: '/:pathMatch(.*)*', redirect: '/documents' }
]

const router = createRouter({
  history: createWebHashHistory(),
  routes
})

router.afterEach((to) => {
  const title = to.meta?.title
  document.title = title ? `${title} - 本地知识库智能问答系统` : '本地知识库智能问答系统'
})

export default router
