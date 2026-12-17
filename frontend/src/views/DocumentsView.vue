<script setup>
/**
 * 文档管理页（PHASE 5-B-1）。
 *
 * 本页把 Java 后端**已有**的文档接口接到浏览器上，全部数据来自真实后端：
 *   GET    /api/documents        列表
 *   POST   /api/documents        上传（multipart，字段 file）→ 201
 *   DELETE /api/documents/{id}   删除
 *
 * 设计约束（对应 PHASE-5-B1-ACCEPTANCE-CRITERIA.md）：
 * 1. 不做乐观更新：上传/删除结束后一律以服务端返回的列表为准；
 * 2. 上传不设前端超时（后端处理可能远超 15 秒默认值），进度用"已耗时"如实展示，
 *    不伪造百分比（fetch 无上传进度事件）；
 * 3. 删除必须检查 fileDeleted 与 message，不能仅凭 HTTP 200 提示"删除成功"；
 * 4. 错误提示按后端 error 码分派（PROCESSING_FAILED 是 422，按状态码翻译会误导）；
 * 5. 服务未就绪时禁用上传（后端此时必然返回 503 SERVICE_NOT_READY）。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'

import {
  ALLOWED_EXTENSIONS,
  deleteDocument,
  describeDocumentError,
  listDocuments,
  MAX_UPLOAD_BYTES,
  uploadDocument,
  validateFileBeforeUpload
} from '@/api/documents'
import DocumentStatusTag from '@/components/documents/DocumentStatusTag.vue'
import { useReadiness } from '@/composables/useReadiness'

const { state: readiness, refresh: refreshReadiness } = useReadiness()

const rows = ref([])
const loading = ref(false)
const loadError = ref(null)
const lastLoadedAt = ref(null)

const uploading = ref(false)
const uploadingName = ref('')
const uploadingElapsed = ref(0)
const deletingId = ref('')
const fileInputRef = ref(null)

let elapsedTimer = null

const canUpload = computed(() => Boolean(readiness.ready) && !uploading.value)
const acceptAttr = computed(() => ALLOWED_EXTENSIONS.map((ext) => `.${ext}`).join(','))
const maxSizeMb = Math.floor(MAX_UPLOAD_BYTES / 1024 / 1024)

function formatBytes(bytes) {
  const value = Number(bytes)
  if (!Number.isFinite(value) || value < 0) return '—'
  if (value < 1024) return `${value} B`
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KB`
  return `${(value / 1024 / 1024).toFixed(2)} MB`
}

function formatDateTime(value) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  const pad = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(
    date.getHours()
  )}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

/** 拉取列表。失败时保留上次成功的数据并在页面上说明，不静默清空。 */
async function refresh() {
  loading.value = true
  loadError.value = null
  try {
    const data = await listDocuments()
    rows.value = Array.isArray(data) ? data : []
    lastLoadedAt.value = new Date()
    // 上传/删除会改变索引计数，这里同步刷新顶部就绪状态，
    // 避免「表格已更新、汇总条仍是旧值」的页面内部不一致（useReadiness 默认 30 秒轮询一次）。
    refreshReadiness()?.catch?.(() => {})
  } catch (error) {
    loadError.value = describeDocumentError(error)
  } finally {
    loading.value = false
  }
}

function startElapsedTimer() {
  stopElapsedTimer()
  const startedAt = Date.now()
  uploadingElapsed.value = 0
  elapsedTimer = setInterval(() => {
    uploadingElapsed.value = Math.floor((Date.now() - startedAt) / 1000)
  }, 500)
}

function stopElapsedTimer() {
  if (elapsedTimer) {
    clearInterval(elapsedTimer)
    elapsedTimer = null
  }
}

function pickFile() {
  if (!canUpload.value) return
  fileInputRef.value?.click()
}

async function onFileChange(event) {
  const input = event.target
  const file = input.files && input.files[0] ? input.files[0] : null
  // 立即重置，保证再次选择同一个文件也能触发 change
  input.value = ''
  if (!file) return

  const invalidReason = validateFileBeforeUpload(file)
  if (invalidReason) {
    ElMessage.warning(invalidReason)
    return
  }
  await doUpload(file)
}

async function doUpload(file) {
  // 入口再判一次：真实用户不会连点，但拖拽/脚本化触发可能在同一次 tick 内
  // 连发两次 change 事件，仅靠按钮 loading 不足以拦住重复提交。
  if (uploading.value) return
  uploading.value = true
  uploadingName.value = file.name
  startElapsedTimer()
  try {
    const result = await uploadDocument(file)
    const name = result?.fileName || file.name
    const chunkCount = result?.chunkCount ?? 0
    if (result && result.indexSynced === false) {
      // 已入库但索引未同步：不能当成完全成功
      ElMessage.warning({
        message: `文档已入库（${name}，${chunkCount} 个片段），但索引同步失败：${
          result.indexWarning || '可通过索引重建恢复'
        }`,
        duration: 8000
      })
    } else {
      ElMessage.success(`上传成功：${name}，共 ${chunkCount} 个片段`)
    }
    await refresh()
  } catch (error) {
    const desc = describeDocumentError(error, { fileName: file.name })
    ElMessageBox.alert(desc.detail, desc.title, {
      type: 'error',
      confirmButtonText: '我知道了'
    })
    // 处理失败也可能在库中留下 FAILED 记录，刷新让用户看到真实状态
    if (desc.code !== 'SERVICE_NOT_READY' && desc.code !== 'NETWORK') {
      await refresh()
    }
  } finally {
    uploading.value = false
    uploadingName.value = ''
    stopElapsedTimer()
  }
}

async function handleDelete(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除文档「${row.fileName}」吗？将同时移除其索引数据与本地文件，操作不可恢复。`,
      '删除文档',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消'
      }
    )
  } catch {
    return // 用户取消
  }

  deletingId.value = row.id
  try {
    const result = await deleteDocument(row.id)
    if (result && result.fileDeleted === false) {
      // HTTP 200 但文件清理失败：必须如实提示，不能报"删除成功"
      ElMessage.warning({
        message: result.message || '文档记录已删除，但本地文件清理失败，请人工检查',
        duration: 8000
      })
    } else {
      ElMessage.success(result?.message || '删除成功')
    }
    await refresh()
  } catch (error) {
    const desc = describeDocumentError(error, { fileName: row.fileName })
    ElMessageBox.alert(desc.detail, desc.title, {
      type: 'error',
      confirmButtonText: '我知道了'
    })
    if (desc.code !== 'SERVICE_NOT_READY' && desc.code !== 'NETWORK') {
      await refresh()
    }
  } finally {
    deletingId.value = ''
  }
}

onMounted(refresh)
onBeforeUnmount(stopElapsedTimer)
</script>

<template>
  <section class="page-card">
    <header class="page-card__header">
      <div>
        <h2 class="page-card__title">文档管理</h2>
        <p class="page-card__desc">
          上传 PDF / DOCX / TXT 文档，系统会自动解析、切片并建立检索索引。
        </p>
      </div>
      <div class="page-card__summary">
        <span class="page-card__summary-item">
          索引文档 <strong>{{ readiness.index?.documentCount ?? '—' }}</strong>
        </span>
        <span class="page-card__summary-item">
          索引片段 <strong>{{ readiness.index?.chunkCount ?? '—' }}</strong>
        </span>
      </div>
    </header>

    <div class="toolbar">
      <div class="toolbar__actions">
        <input
          ref="fileInputRef"
          class="toolbar__file-input"
          type="file"
          :accept="acceptAttr"
          @change="onFileChange"
        />
        <el-button
          type="primary"
          :loading="uploading"
          :disabled="!canUpload"
          @click="pickFile"
        >
          {{ uploading ? '处理中…' : '选择并上传文档' }}
        </el-button>
        <el-button :loading="loading" :disabled="loading" @click="refresh">刷新</el-button>
      </div>
      <div class="toolbar__hint">
        <span>支持 {{ ALLOWED_EXTENSIONS.join(' / ') }}，单文件不超过 {{ maxSizeMb }} MB</span>
        <span v-if="!readiness.ready" class="toolbar__hint-warn">
          服务未就绪，上传暂不可用
        </span>
        <span v-else-if="lastLoadedAt">
          最后一次刷新：{{ formatDateTime(lastLoadedAt) }}
        </span>
      </div>
    </div>

    <el-alert
      v-if="uploading"
      class="state-alert"
      type="info"
      :closable="false"
      show-icon
      :title="`正在上传并解析：${uploadingName}`"
    >
      <div class="state-alert__body">
        已耗时 {{ uploadingElapsed }} 秒。文档解析与向量化在服务端同步执行，完成前请勿重复点击。
        <span class="text-muted">（浏览器端不提供上传百分比，此处只用耗时如实表示进度）</span>
      </div>
    </el-alert>

    <el-alert
      v-if="loadError"
      class="state-alert"
      type="error"
      :closable="false"
      show-icon
      :title="loadError.title"
    >
      <div class="state-alert__body">
        {{ loadError.detail }}
        <span v-if="rows.length" class="text-muted">
          下方展示的是上一次成功加载的数据（{{ formatDateTime(lastLoadedAt) }}）。
        </span>
      </div>
    </el-alert>

    <div v-if="rows.length" class="table-wrap">
      <el-table v-loading="loading" :data="rows" border stripe size="default">
        <el-table-column label="文件名" min-width="240">
          <template #default="{ row }">
            <span class="cell-name">{{ row.fileName }}</span>
            <el-tag class="cell-type" size="small" type="info" effect="plain">
              {{ row.fileType }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="大小" width="110" align="right">
          <template #default="{ row }">{{ formatBytes(row.fileSize) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="120" align="center">
          <template #default="{ row }">
            <el-tooltip
              :content="row.errorMessage || ''"
              :disabled="!row.errorMessage"
              placement="top"
            >
              <span class="cell-status">
                <DocumentStatusTag :status="row.status" />
              </span>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column label="片段数" width="100" align="right">
          <template #default="{ row }">{{ row.chunkCount ?? 0 }}</template>
        </el-table-column>
        <el-table-column label="创建时间" width="180">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="110" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              type="danger"
              link
              :loading="deletingId === row.id"
              :disabled="row.status === 'PENDING' || deletingId === row.id"
              @click="handleDelete(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <p v-if="rows.some((item) => item.status === 'PENDING' || item.status === 'DELETING')"
         class="table-note"
      >
        存在「处理中」或「删除中」的文档：这是上一次操作未完成留下的状态，可稍后刷新查看结果；
        「删除中」可直接再次点击删除重试。
      </p>
    </div>

    <div v-else-if="loading" class="state-block">正在加载文档列表…</div>

    <div v-else-if="loadError" class="state-block state-block--error">
      列表加载失败，请点击「刷新」重试。
    </div>

    <el-empty v-else description="知识库中暂无文档，请上传 PDF / DOCX / TXT 文件" />
  </section>
</template>

<style scoped>
.page-card {
  background: #ffffff;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  padding: 24px;
}

.page-card__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}

.page-card__title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  color: #111827;
}

.page-card__desc {
  margin: 6px 0 0;
  font-size: 13px;
  color: #6b7280;
}

.page-card__summary {
  display: inline-flex;
  gap: 16px;
  font-size: 13px;
  color: #4b5563;
}

.page-card__summary-item strong {
  color: #111827;
  font-weight: 600;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 0 16px;
  border-top: 1px solid #f3f4f6;
}

.toolbar__actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.toolbar__file-input {
  display: none;
}

.toolbar__hint {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  font-size: 12px;
  color: #9ca3af;
  flex-wrap: wrap;
}

.toolbar__hint-warn {
  color: #d97706;
}

.state-alert {
  margin-bottom: 16px;
}

.state-alert__body {
  margin-top: 2px;
  font-size: 13px;
  line-height: 1.6;
}

.table-wrap {
  margin-top: 4px;
}

.cell-name {
  color: #111827;
}

.cell-type {
  margin-left: 8px;
}

.cell-status {
  display: inline-flex;
}

.table-note {
  margin: 12px 0 0;
  font-size: 12px;
  color: #9ca3af;
  line-height: 1.6;
}

.state-block {
  padding: 48px 0;
  text-align: center;
  font-size: 13px;
  color: #9ca3af;
}

.state-block--error {
  color: #dc2626;
}
</style>
