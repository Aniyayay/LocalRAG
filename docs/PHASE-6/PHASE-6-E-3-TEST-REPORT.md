# PHASE 6-E-3 核心功能回归测试报告

- 日期：2026-12-17
- 被测：当前正式便携包（启动器 `A4DAFBBA…`、jar `6CA78B50…`、`data-guard.ps1` `58227BE6…`）
- 环境：`.tmp\phase-6-e-3-run\` 下 5 个隔离根（目录名含中文与空格），`runtime\`/`app\python\`/`app\java\` 目录联接指向便携包；Ollama 目标为不可达 `http://127.0.0.1:1`（在线根除外，指向 `11434` 只读检查）
- 结论：**有效断言 112 项 PASS / 0 FAIL**；**NOT TESTED** 6 项（真实生成、真实模型切换、OWNED 启停、`CONSISTENCY_BROKEN` 端到端、干净机、非空 data 升级模拟）
- 真实 Ollama：**未执行任何生成请求**；仅只读状态检查（`/api/version`，及被测服务发起的 `/api/tags`、`/api/show`）；Ollama PID 18740 全程未变
- 正式数据：**无变化**（见 §6）

---

## 一、汇总

| 脚本 | 覆盖 | 结果 |
| --- | --- | --- |
| `e3-a.ps1`（根 `中文 与 空格 根`） | 首次启动、重复启动复用、BOM 配置读取、`/settings` 入口、文档上传 3 格式、列表/详情/索引、删除、问答降级、空检索拒答、停止、重启恢复、配置保留 | **54 PASS / 2 FAIL**（2 项为测试脚本缺陷，已在 `e3-b.ps1` 中重测通过：见 §2） |
| `e3-b.ps1`（根 `普通 根`） | 端口冲突（8080+8081 被占 → 8088）、`/settings` 实际状态码、空检索拒答（UTF-8 解码）、`PUT /api/ollama/model` 语义 | **18 PASS / 0 FAIL** |
| `e3-c.ps1`（根 `在线Ollama 只读 根` + `版本过高 根` + `损坏库 根`） | 真实 Ollama 只读状态、`USER_EXISTING` 保护、`user_version=99` 停止、损坏库停止 | **24 PASS / 0 FAIL** |
| `e3-ownership.ps1`（根 `中文 与 空格 根`，占位进程） | 进程归属与停止保护 4 分支 | **16 PASS / 0 FAIL** |
| **合计（有效断言）** | — | **112 PASS / 0 FAIL** |

日志：`out\e3-a.log`(15,956 B)、`out\e3-b.log`(4,236 B)、`out\e3-c.log`(8,368 B)、`out\e3-ownership.log`(3,928 B)；各次启动/停止的 stdout/stderr/exitcode 与状态快照在 `out\a-*`、`out\b-*`、`out\c-*`。

---

## 二、`e3-a.ps1` 首轮 6 项 FAIL 的归因（**均为测试脚本缺陷，非产品缺陷**）

| 现象 | 原因 | 修正与复核 |
| --- | --- | --- |
| 3 项上传断言 FAIL（期望 HTTP 200） | 上传接口实际返回 **201 Created** | 断言放宽为 2xx；实测 201 与响应 JSON 正确（见 §3-B） |
| 空检索拒答中文断言 FAIL | `Invoke-WebRequest` 在 `Content-Type` 无 charset 时按 ISO-8859-1 解码 → 中文变乱码 | `e3-b` 改用 `RawContentStream` 按 **UTF-8** 解码 → 断言通过（`未检索到相关资料，无法根据当前知识库回答该问题。`） |
| `/settings` 断言 FAIL | 前端为 `createWebHashHistory`，`/settings`（无 `#`）本就 404 | `e3-b` 用 `curl -w %{http_code}` 实测：`/` 200、`/settings` **404**、`/#/settings` 200，并断言 chunk 200 → PASS |

第二轮 `e3-a`（修正状态码期望、UTF-8 解码、删除后断言）后为 54 PASS / 2 FAIL；剩余 2 项即上表后两项，已在 `e3-b` 正式验证通过。**最终结论：0 个产品缺陷 FAIL。**

---

## 三、分组明细（实测摘录）

### A 启动与停止

| 断言 | 实测 |
| --- | --- |
| 首次启动 | exit=0（37.1 s）；状态 `READY`；`/api/health 200`；`/api/index/status ready=true`；首页 200 且 `application-name=LocalRAG`；日志 `端口选定：Python=8001，Java=8081`、`首页五项全部通过`、`启动完成：http://127.0.0.1:8081/` |
| 重复启动 | 第二次 `start` exit=0（1.4 s）；日志「已有 LocalRAG 实例在运行（Java 端口 8081），复用，不重复启动」；`instanceId` 未变（`ccb5880a…`）；java/python PID 未变；java 进程数 1→1 |
| 停止 | exit=0（19.0 s）；「Java：进程已停止（未使用强制终止）」「Python：进程已停止（未使用强制终止）」；`STOPPED`；8081/8001 释放；两个 PID 均已退出 |
| 端口冲突（一） | 8080 被 `steamwebhelper`(21316) 占用 → 日志「`[WARN] 端口 8080 被其他程序占用，跳过（不终止该进程）`」→ 选 **8081** |
| 端口冲突（二） | 再人为占用 8081（本测试 `TcpListener`）→ 选 **8088**；占用进程未被终止；8088 上 `/api/health 200` |
| 中文与空格路径 | 根 `…\phase-6-e-3-run\中文 与 空格 根` 全程可用；`/api/ollama/status` 的 `configPath` 显示完整中文路径 |
| 重启 | 再次 `start` exit=0（17.9 s）；文档与索引恢复（见 B）；再 `stop` → `STOPPED` |

### B 文档管理

| 断言 | 实测 |
| --- | --- |
| 上传 TXT | HTTP **201** `{"documentId":"8c1d43c5…","fileName":"01-chinese-facts.txt","fileType":"txt","fileSize":131,"status":"READY","chunkCount":1,"indexSynced":true}` |
| 上传 DOCX | HTTP **201** `…fileName":"02-chinese-facts.docx","fileSize":36729,"chunkCount":1,status=READY` |
| 上传 PDF（2 页） | HTTP **201** `…"fileType":"pdf","fileSize":2672,"chunkCount":2,status=READY` |
| 列表 | `GET /api/documents` → 3 条，状态全 `READY`，`chunkCount` 合计 4 |
| 详情 | `GET /api/documents/{id}` → 200；字段含 id/fileName/fileType/fileSize/status/chunkCount/createdAt/updatedAt/errorMessage/indexSynced |
| 索引计数 | `/api/index/status` → `document_count=3, chunk_count=4, faiss_ready=true, bm25_ready=true, ready=true` |
| 上传失败一致性 | 空文件 → **400** `{"error":"VALIDATION_ERROR","message":"上传文件为空"}`；`.md` → **400** `{"error":"VALIDATION_ERROR","message":"不支持的文档格式: md（仅支持 pdf/docx/txt）"}`；文档数 3→3（**无残留记录**） |
| 删除 | `DELETE /api/documents/{id}` → 200 `{"deleted":true,"fileDeleted":true,"message":"删除成功"}`；列表 3→2；`uploads\{id}\` 下**文件已移除**（残留文件数 0） |
| 删除后空目录 | `data\uploads\{id}\` **空目录保留**（F-1，低风险小缺口，已记录不修） |
| 重启恢复 | 重启后 `/api/documents` 仍 2 条 READY；`/api/index/status document_count=2, chunk_count=3, faiss=true, bm25=true` |

### C 问答

| 断言 | 实测 |
| --- | --- |
| 空检索拒答 | `POST /api/chat`（空索引）→ 200：`{"answer":"未检索到相关资料，无法根据当前知识库回答该问题。","refused":true,"model":"qwen2.5:7b","sources":[],"retrieval":{"top_k":5,"candidate_k":20,"hits":0},"persisted":true}` → **refused=true、hits=0、sources 为空**（未调用 LLM） |
| Ollama 不可用时的降级 | 有文档时 `POST /api/chat` → **HTTP 502** `{"error":"INTERNAL_AI_HTTP_ERROR","upstreamStatus":502,"message":"内部 AI 服务返回 HTTP 502"}`（不伪装成功/拒答）；随后 `/api/health` 200、`/api/documents` 200 |
| 真实 Ollama 只读状态 | 在线根 `/api/ollama/status`：`connection={reachable:true,state:"REACHABLE",version:"0.40.21"}`；`models={listAvailable:true,count:3,installed:["nomic-embed-text:latest","qwen2.5:7b","deepseek-r1:7b"],configuredModelExists:true}`；`qa.ready=true, runtimeModel=deepseek-r1:7b`；`consistency={consistent:true,syncState:"ALIGNED"}` |
| `USER_EXISTING` 保护 | 状态 `ollama.status=USER_EXISTING`、`pid=18740`（= 真实监听 PID）、`addressClass=C-1`；`stop` 日志「Ollama：记录状态为 USER_EXISTING，不归本应用管理，不停止」；停止后 Ollama PID 仍 18740、`/api/version` 仍 `{"version":"0.40.21"}` |
| 真实生成 | **NOT TESTED**：脚本未发送任何生成请求 |

### D 设置页面 / 配置

| 断言 | 实测 |
| --- | --- |
| BOM 配置端到端 | 配置前 3 字节 `EF BB BF`；`/api/ollama/status.config` = `{baseUrl:"http://127.0.0.1:1", model:"qwen2.5:7b", proxyMode:"direct", baseUrlSource/modelSource/proxySource:"file", valid:true, errors:[]}` |
| 离线状态展示 | `connection={pythonAvailable:true, reachable:false, state:"UNREACHABLE", errorKind:"timeout"}`；`qa.ready=false` 且 `reason` 非空、`checks` 4 条 `ok=false`；`models.listAvailable=false`；`consistency.consistencyBroken=false`（`syncState=SKIPPED`） |
| 模型列表 | 在线根 3 个模型（见 C 表）；离线根不可用 |
| `/settings` | `GET /` 200、`GET /settings` **404**（hash 模式设计）、`GET /#/settings` 200、`SettingsView-BK_yKnyL.js` 200、`SettingsView-DgiF0iLn.css` 200 |
| `PUT /api/ollama/model` | `{}` → **400**「模型名不能为空」；`{"model":"qwen2.5:7b"}`（离线）→ **503**「Ollama 不可用，模型未切换：…（/api/tags）：[WinError 10061]…」；配置文件 SHA 未变 |
| `CONSISTENCY_BROKEN` | 端到端**不可构造** → NOT TESTED（单测覆盖） |
| 用户当前模型 | **未被修改**（未对在线根发送 PUT；离线根 PUT 被 503 拒绝） |

### E 数据保护

| 断言 | 实测 |
| --- | --- |
| `user_version=99` | `start` exit=1（0.9 s）；「数据保护：数据库由更高版本的程序创建（schema user_version=99，本程序最高支持 1）。本程序不会自动迁移数据库，已停止启动；请改用匹配版本的程序，不要删除数据。」；DB SHA 未变；无状态文件 |
| 损坏库 | `start` exit=1（0.9 s）；「数据库文件异常，已停止启动：数据库文件不完整（不足 64 字节）；文件=…。本程序不会覆盖或迁移该文件，请先备份后人工检查。」；文件 SHA 未变；无状态文件 |
| 备份（正常/多次/递归） | 见 E-2 修复验证（41/0）与本轮 A 组复核（8/8）：3 连备份每次 2 文件、体积相同、无嵌套、manifest 各 2 条 SHA |
| 配置保留 | 全流程后隔离根 `config\localrag.properties` SHA 未变（`B786E9278EAB…`、`EDF61FE18793…`） |

### 进程归属与停止保护（`e3-ownership.ps1`，16 项 PASS）

| 分支 | 实测 |
| --- | --- |
| 3-A 记录名称不符 | 拒绝（「身份核验未通过：进程名不符（记录 ollama / 实际 powershell）」）；占位进程存活；记录被清空 |
| 3-C 地址分类 C-3 | 拒绝（「地址分类 C-3 不允许关闭」）；占位进程存活 |
| 3-D 记录 PID 已不存在 | 「进程已不存在（视为已停止）」；占位进程未被牵连 |
| 3-B 身份完全一致 | 「身份核验通过，仅温和停止」→ 本次结果 **kept**（不强制结束）；状态仍 `STOPPED`；`ollama` 记录保留 `OWNED` |
| 真实 Ollama | PID 仍 18740；`/api/version` 正常（未被影响） |

---

## 四、与历史测试的区别

| 项 | 历史证据（仅作基线） | 本次 E-3 |
| --- | --- | --- |
| 被测启动器 | E-1 的 `6207D3D8…`（仅 E-1 修复） | **正式包 `A4DAFBBA…`**（E-1 修复 + E-2 数据保护钩子） |
| 被测 jar | E-1 的 `6CA78B50…`（重打包） | 同（**正式包**内） |
| 被测环境 | `.tmp\phase-6-e-2-verify\`（E-2）、`.tmp\phase-6-e-1-workspace\`（E-1） | **新的** `.tmp\phase-6-e-3-run\`（5 个根，含中文+空格名） |
| 覆盖范围 | E-1：空格路径 + mock + Java 单测；E-2：备份/保护/BOM | 本轮新增：文档上传 3 格式、列表/详情、删除、重启恢复、上传失败一致性、空检索拒答、问答降级、真实 Ollama 只读状态 + `USER_EXISTING`、端口冲突 8080→8081→8088、`PUT` 语义、`/settings` 状态码、归属回归 |
| 6-C 61 项 | 6-C 原记录 | 未逐条全量重跑（R-11 仍记 PARTIAL），关键项已在本轮覆盖 |

---

## 五、NOT TESTED（不得省略）

1. 真实模型生成（Ollama 可用时 `/api/chat` 生成链路）——未授权，本轮 0 次生成请求。
2. 真实模型切换端到端（`PUT` 成功路径 / 写配置 / 重启保持）——未授权。
3. 真实 `OWNED` 启动与温和停止——未授权；`USER_EXISTING` 保护已 PASS。
4. `CONSISTENCY_BROKEN` 端到端——环境不可构造；单测覆盖。
5. 干净 Windows（无 JDK/Python/Node/VC++ 运行库）整包验收——属 E-4；R-1 未处理。
6. 非空 `data\` 的升级模拟（真实用户数据 + 替换程序文件）——属 E-4/后续。

## 六、保护核对（测试前/后）

| 对象 | 结果 |
| --- | --- |
| 正式库 | 1,060,864 B / `5F68915ECBECBF1B…` 未变 |
| 正式 uploads | 2 文件未变（`<示例文档A>.docx`、`<示例文档B>.docx`） |
| `config\`（正式/便携） | 均不存在 |
| 便携包 | 测试中因目录联接新增 21 个 `.pyc`（backend 19 + runtime Lib 2）→ 已移入 `.tmp\phase-6-e-3-run\cleaned-pycache\` → **恢复 24,131 文件**；jar/启动器/模块 SHA 未变（仅 D-1/D-2 授权修复的 `backup-data.bat`/`VERSION.txt` 变化） |
| 便携 `data\`/`logs\`/`tmp\` | 0 / 0 / 0 |
| Ollama | PID 18740 未变；`/api/version` 正常；未被操作 |
| 端口 | 8001/8002/8081/8088 空闲；8080 仍为第三方 `steamwebhelper`(21316) |
| 进程 | 无 java / LocalRAG-python 残留 |
| 其他项目 | 未操作（DSH node 2 个，正常） |

## 七、遗留风险

1. R-1 VC++ 运行库（高）→ 干净机 NOT TESTED（E-4）。
2. 真实生成 / 模型切换 / OWNED 启停未验证（需授权）。
3. F-1 删除后空 `uploads\{id}\` 目录残留（低，未修）。
4. 6-C 61 项未全量重跑（R-11）。
5. 中文路径本轮**已实测通过**（此前为"未确认"）；干净机复核仍待 E-4。
