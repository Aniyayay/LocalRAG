<script setup>
/**
 * 文档状态标签（PHASE 5-B-1）。
 *
 * 把后端 documents.status 的取值统一翻译成中文标签与配色，供列表与后续详情复用，
 * 避免状态文案在多处漂移。
 *
 * 状态来源（见 java-backend model/DocumentStatus.java）：
 *   PENDING 已接收、处理中
 *   READY   业务数据已入库
 *   ACTIVE  PHASE 3-C-2 历史遗留取值，语义等同 READY
 *   FAILED  处理失败（errorMessage 有值）
 *   DELETING 删除中（删除未完成，可重试）
 */
import { computed } from 'vue'

import { DOCUMENT_STATUS } from '@/api/documents'

const props = defineProps({
  status: { type: String, default: '' }
})

const STATUS_META = Object.freeze({
  [DOCUMENT_STATUS.PENDING]: { label: '处理中', type: 'info' },
  [DOCUMENT_STATUS.READY]: { label: '就绪', type: 'success' },
  [DOCUMENT_STATUS.ACTIVE]: { label: '就绪', type: 'success' },
  [DOCUMENT_STATUS.FAILED]: { label: '失败', type: 'danger' },
  [DOCUMENT_STATUS.DELETING]: { label: '删除中', type: 'warning' }
})

const meta = computed(() => {
  const key = props.status || ''
  const known = STATUS_META[key]
  if (known) return known
  // 未知取值不猜测语义，原样显示，便于发现后端新增状态
  return { label: key || '未知', type: 'info' }
})
</script>

<template>
  <el-tag :type="meta.type" effect="light" size="small" disable-transitions>
    {{ meta.label }}
  </el-tag>
</template>
