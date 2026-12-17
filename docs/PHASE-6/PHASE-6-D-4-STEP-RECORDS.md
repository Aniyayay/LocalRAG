# PHASE 6-D-4 步骤记录

- 阶段：PHASE 6-D-4（启动器集成 + 便携包构建集成）
- 日期：2026-12-15
- 纪律：严格按 A → B → C → D 顺序推进；每步先备份、再改、再验证；不越界（不改业务代码 / 不动 SQLite 结构 / 不动 Ollama 配置 / 不动系统代理 / 不动模型清单 / 不启动或关闭真实 Ollama）

---

## 阶段 A：启动器读取便携根配置并向 Python 注入环境变量

| 步 | 动作 | 结果 |
| --- | --- | --- |
| A-1 | 备份 `LocalRAG-Portable\app\launcher\localrag.ps1`（6-C 版，36,290 B / 763 行 / `D87AEFBE273A337D…`）到 `.tmp\phase-6-d-4-backup\localrag.ps1.6c` | 完成 |
| A-2 | 新增 `ollama-lifecycle.ps1`（配置解析 + 地址分类 + 计划 + 身份核验 + 可停止判定，全部为纯函数） | 完成（19,096 B / 424 行） |
| A-3 | 改 `localrag.ps1`：点源模块；`$script:ConfigFile`；`Start-JavaService` 加 `--localrag.config.path`；`Start-PythonService` 注入 4 个 `LOCALRAG_OLLAMA_*` 并清理历史键 `LOCALRAG_OLLAMA_USE_PROXY`（派生后恢复原值）；新增 `-OllamaDecision` 参数 | 完成 |
| A-4 | 建隔离测试根 `.tmp\phase-6-d-4-test\`（`runtime`、`app\python` 为 Junction；`app\java`、`app\launcher`、`config`、`data`、`logs`、`tmp` 为实体；`config\localrag.properties` = 11434 / deepseek-r1:7b / direct） | 完成 |
| A-5 | 首次启动验证 | **发现异常**：`Invoke-OllamaStartup` 赋值 `$state.ollama` 报「属性 ollama 不存在」→ 给 `New-State` 增加 `ollama = $null`，新增 `Set-StateProperty` 安全赋值；复跑通过 |
| A-6 | 修复 PS 5.1 解析错误（双引号中文串内嵌 ASCII 双引号 `"不启动"` → 改为「不启动」） | 完成，语法校验 0 错误 |
| A-7 | 验证环境变量注入（真实子进程读回） | 场景一日志：`Python 的 Ollama 环境变量：BASE_URL=http://127.0.0.1:11434 MODEL=deepseek-r1:7b PROXY_MODE=direct PROXY_ENABLED=false`；Python `/internal/health` 返回一致值 |

---

## 阶段 B：Ollama 生命周期与身份保护（mock 测试）

| 步 | 动作 | 结果 |
| --- | --- | --- |
| B-1 | 实现 `Resolve-OllamaPlan`、`Test-OllamaOwnedRecord`、`Test-OllamaStoppable`、`Get-OllamaEnvMap`、`Resolve-OllamaAddressClass` 等纯函数 | 完成 |
| B-2 | 在 `localrag.ps1` 内实现 `Invoke-OllamaStartup`（返回分类记录，任何分支都不影响启动退出码）、`Invoke-OllamaShutdown`（`stopped/gone/refused/kept/skipped`，只走温和停止，复用 `signal -TargetPid`，无强制结束分支）、`Ask-OllamaStart`（WinForms，默认「不启动」）、`Find-OllamaExe`、`Test-OllamaEndpoint`、`Get-OllamaListenerIdentity` | 完成 |
| B-3 | 编写 `.tmp\phase-6-d-4-tests\ollama-lifecycle-mock-tests.ps1`（233 行），覆盖配置读取 / 解析 / 冲突 / 环境变量映射（含「不含 `_proxy` 结尾键」）/ 地址分类 / 计划矩阵 / 归属核验 / 可停止判定 | **PASS 72 / FAIL 0**（本轮复跑仍为 72/0） |
| B-4 | 修正一处测试期望：base-url 尾部 `/` 被裁剪是既定行为（与 Java/Python 一致），改测试而非改实现 | 完成 |
| B-5 | **未执行**：真实 Ollama 的启动与关闭（任务书未授权） | 明确标注 NOT TESTED |
| B-6 | 场景三（占位进程验证身份保护 4 分支） | **PASS 16 / FAIL 0**（见测试报告） |

---

## 阶段 C：便携包构建集成

| 步 | 动作 | 结果 |
| --- | --- | --- |
| C-1 | 备份：便携 jar、`java-backend\target` jar（均 `C18CDC69…`）、6-D-3 版 `frontend\dist`（7 文件）、6-C 版便携 Python 后端（17 文件）到 `.tmp\phase-6-d-4-backup\` | 完成 |
| C-2 | 隔离前端构建（`.tmp\phase-6-d-4-build\frontend-dist`，vite，1,636 modules，6.92 s） | 完成，9 文件 |
| C-3 | 以隔离产物替换 `frontend\dist`（7 → 9 文件，新增 `SettingsView-BK_yKnyL.js` / `SettingsView-DgiF0iLn.css`） | 完成，逐文件 SHA 与隔离产物 9/9 一致 |
| C-4 | 首次用 `mvn -o -B -DskipTests package` → jar 内出现 **12** 个静态文件（9 新 + 3 旧：`index-l5U3xEo_.js`、`ChatView-CLthZINk.js`、`DocumentsView-YcxQI-V_.js`） | **发现缺陷**：未带 `clean`，旧哈希文件名残留 |
| C-5 | 改用 `mvn -o -B -DskipTests clean package` 重打包 | jar 36,989,757 B / `C6821B1B371ECE9C…`，静态文件恰 9 个，无残留 |
| C-6 | 更新便携 jar（`C18CDC69…` → `C6821B1B…`）与便携启动器（两个 `.ps1`） | 完成 |
| C-7 | 端到端验证（场景一） | 首次运行 **3 项 FAIL**：`/api/ollama/status` 返回 `UNKNOWN/python_unavailable/内部 AI 服务返回 HTTP 404` |
| C-8 | 定位：便携 `app\python\backend\` 停在 6-C 版本（缺 `ollama_config.py`、`ollama_client.py`，`internal_api\app.py` 18,051 B / `service.py` 20,672 B / `schemas.py` 5,463 B / `rag_pipeline.py` 17,486 B 均为旧版） | 完成定位（备份已在 C-1 完成） |
| C-9 | 以仓库 `backend\` 覆盖同步便携 Python 后端（4 改 2 增：`internal_api\app.py`、`internal_api\schemas.py`、`internal_api\service.py`、`rag_pipeline.py` + 新增 `ollama_config.py`、`ollama_client.py`），清理 3 个过期 `__pycache__` | 完成，17 → 19 文件，逐文件 SHA 比对 0 差异 |
| C-10 | 修正验证脚本缺陷：`$home` 只读变量 → `$homeResp`；`Start-Process` 未缓存 `.Handle` 导致 `ExitCode` 为空 → 缓存句柄并如实标注；环境变量证据改取 Python `/internal/health`（Java DTO 不透传 6-D-1 字段） | 完成 |
| C-11 | 场景一复跑 | **PASS 42 / FAIL 0** |
| C-12 | 场景二（不可达地址 + qwen2.5:7b + system 代理） | 首次 42/1（一致性断言语义写错）→ 修正断言 → **PASS 43 / FAIL 0** |
| C-13 | 场景三（身份保护） | **PASS 16 / FAIL 0** |
| C-14 | 确认未创建 `LocalRAG-Portable\config\`、便携 `data\` 与 `uploads\` 未被改动、正式库未改动 | 完成 |

---

## 阶段 D：验收与回归

| 步 | 动作 | 结果 |
| --- | --- | --- |
| D-1 | 构建 11 项验收矩阵（见测试报告 §2） | 10 项 PASS，1 项 NOT TESTED（真实 Ollama 生命周期，未授权） |
| D-2 | 回归：Java `mvn -o -B test` | Tests run 352 / Failures 0 / Errors 0 / Skipped 1，BUILD SUCCESS |
| D-3 | 回归：Python `python -m unittest discover -s tests` | Ran 517 tests in 13.295s，OK |
| D-4 | 回归：前端 `node tests\run-all.mjs` | 52 pass / 0 fail |
| D-5 | 回归：Ollama mock 测试 | 72 PASS / 0 FAIL |
| D-6 | 完整性核对：正式库 `data\localrag.db`（1,060,864 B / `5F68915ECBECBF1B…`）、便携库 `LocalRAG-Portable\data\localrag.db`（40,960 B / `5BB0AD1043DDCA24…`）、`schema.sql`（1,502 B / `17AD25DA…`）、`pom.xml`（3,275 B / `12AF32ED…`）、`start.bat`、`stop.bat` 全部未变 | 一致 |
| D-7 | 确认真实 Ollama 未被触碰（PID 11388 不变，`/api/version` 返回 0.40.21，3 个模型未变） | 一致 |
| D-8 | 产出 4 份报告 | 完成 |

---

## 边界与自检

| 禁止项 | 是否遵守 |
| --- | --- |
| 改动无关业务代码 | 遵守（未改任何 Java/Python/Vue 源码；只新增/修改启动器脚本 + 复制仓库既有后端代码进便携包） |
| 改动 SQLite 表结构 | 遵守（`schema.sql` SHA 未变） |
| 清空/迁移/覆盖正式数据库 | 遵守（正式库与便携库 SHA 均未变；所有写入都在 `.tmp\phase-6-d-4-test\data\`） |
| 下载/删除/拉取模型 | 遵守（未执行任何 ollama pull/rm） |
| 修改 Ollama 配置 | 遵守（未读写 Ollama 自身配置） |
| 修改系统代理 | 遵守（未改注册表/Internet 选项） |
| 关闭用户已有 Ollama | 遵守（场景一 stop 后 PID 仍为 11388） |
| 未授权启动/停止真实 Ollama | 遵守（B-5 标注 NOT TESTED） |
| 影响其他 DSH / SELF 项目 | 遵守（只在 `D:\GraduationProject\LocalRAG` 内操作） |
| 删除旧便携包 / 备份 | 遵守（旧 jar、旧 dist、旧便携 Python 后端全部保留在 `.tmp\phase-6-d-4-backup\`） |
| 未授权清理大临时目录 | 遵守（未删除 `.tmp` 下既有大目录；只清理了便携 backend 内 3 个过期 `__pycache__`，Python 会自动重建） |
| 进入 6-E | 未进入 |
