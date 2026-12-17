import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'

import App from './App.vue'
import router from './router'
import './styles/index.css'

/**
 * 应用入口（PHASE 5-A）。
 *
 * 说明：
 * - Element Plus 采用整包引入，本项目页面规模小，没必要引入按需导入插件；
 * - 语言包固定为简体中文，避免组件内出现英文默认文案。
 */
createApp(App)
  .use(router)
  .use(ElementPlus, { locale: zhCn })
  .mount('#app')
