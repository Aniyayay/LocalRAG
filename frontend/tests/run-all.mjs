/**
 * 前端测试总入口（PHASE 6-D-3）。
 *
 * 为什么不用 `node --test tests/`：
 * 标准 `--test` 模式会为每个测试文件**派生独立子进程**；在某些受限环境（含本项目的
 * 构建沙箱）里子进程创建会被拒绝（`spawn EPERM`）。这里改为在同一进程内依次 import
 * 所有 `*.test.mjs`，行为和断言完全一致，且不依赖子进程派生。
 *
 * 用法：`npm test`（等价于 `node tests/run-all.mjs`）。
 */
import { readdirSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const dir = path.dirname(fileURLToPath(import.meta.url))
const files = readdirSync(dir)
  .filter((name) => name.endsWith('.test.mjs'))
  .sort()

if (files.length === 0) {
  console.error('未找到任何 *.test.mjs 测试文件')
  process.exit(1)
}

for (const name of files) {
  await import(pathToFileURL(path.join(dir, name)).href)
}
