# PHASE 5-B-0 验收结果：隔离启动与基础环境联调

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 阶段编号：**PHASE 5-B-0**
- **文档性质：历史补录 / 回顾性重建**（原验收于 2026-12-11 19:00 完成，当时仅在会话中提交；本文件整理于 2026-12-11）
- 依据：`.tmp/phase-5-b-run2/evidence/`（70 文件）、`.tmp/phase-5-b/`（run1）、本阶段实施报告与集成测试报告
- **证据边界**：本阶段**没有**在实施前冻结的独立「验收标准文档」（该惯例自 5-B-1 才引入）；验收项系依据原阶段会话中确认的验收口径与现存证据重建，**不是当时冻结的文本**

---

## 1. 验收口径说明（重要）

| 项 | 事实 |
|---|---|
| 是否存在独立验收标准文档 | **否**。PHASE 5-B-0 执行时尚未建立「ACCEPTANCE-CRITERIA」文档惯例 |
| 验收口径来源 | 【会话摘要】原阶段执行前确认的验收项（P1–P5、P7、L1–L3、关停完整性） |
| 本文件的定位 | 依据上述口径 + 现存证据重建的**验收结果记录**，不冒充当时冻结的标准 |
| 与后续阶段的差异 | 5-B-1 / 5-C 已具备独立冻结的验收标准（分别 30 项 / 44 项），判定严格度高于本阶段 |

> **不得将本文件的验收项数量与 5-B-1（30 项）、5-C（44 项）直接横向比较**：口径不同、颗粒度不同。

---

## 2. 验收项与判定

### 2.1 环境与通道（P 组）

| 编号 | 验收项 | 判定 | 依据 |
|---|---|---|---|
| **P1** | Python 内部 AI 服务可用 | **PASS** | `status=ok`、`embedding.loaded=true`、`ollama.reachable=true`（`python-health.json`） |
| **P2** | Java 绑定 18080 且身份一致 | **PASS** | `LISTENING pid=16928` == launcher 四元组 MATCH |
| **P3** | `/api/health` 返回本项目标识 | **PASS** | `{"service":"localrag-backend","status":"ok","version":"0.1.0"}` |
| **P4** | 空库启动恢复完成 | **PASS** | `ready=true`、`recovery_phase=COMPLETED`、`index_built=true`、`degraded=false` |
| **P5** | `/api/documents` 返回空数组 | **PASS** | `[]`（0 条） |
| P6 | —— | **不适用** | 原验收序号中 P6 未定义（会话摘要中跳号），本文件不补造 |
| **P7** | 正式数据零变化 | **PASS** | 指纹 SHA MATCH、行差异 0、DB SHA/mtime MATCH、无旁路文件、`data/uploads` 仍不存在 |

### 2.2 三层链路（L 组）

| 编号 | 验收项 | 判定 | 依据 |
|---|---|---|---|
| **L1** | Vite 代理转发正确 | **PASS** | proxy 与 direct 均 `200` / `application/json` / 62 B / SHA **完全相同**；API 路径 200 JSON；非 API 路径 200 `text/html` |
| **L2** | Java 业务接口健康 | **PASS** | 同 P3 / P4 |
| **L3** | 浏览器端到端无异常 | **PASS** | 标题正确、状态灯「服务已就绪」、无横幅、页面内 `/api/*` 均 200、失败资源 0、JS 错误 0、无错误遮罩、截图留证 |

### 2.3 关停与残留

| 编号 | 验收项 | 判定 | 依据 |
|---|---|---|---|
| **S1** | 关停前身份复核 | **PASS** | 三服务四元组 `IDENTITY_BEFORE=MATCH` |
| **S2** | 进程全部退出 | **PASS** | vite/java/python 的 launcher 与 listener 全部 `Exists=False` |
| **S3** | 端口全部释放 | **PASS** | 5173 / 18080 / 8001 全部 `LISTENING=0`、`TCP=False` |
| **S4** | 无身份不明残留 | **PASS** | `ORPHAN_UNVERIFIED=0` |
| **S5** | 临时配置回滚 | **PASS** | `vite.config.js` SHA == `4C7B6E06…B9F0E8`、`node --check`=0 |
| **S6** | 作业回收正确 | **PASS** | `pwsh-3/4/5` 自然结束；`job_kill` 仅记录性调用 |
| **S7** | 总关停标志 | **PASS** | `SHUTDOWN_COMPLETE=True` |

---

## 3. 汇总

| 组 | 项数 | PASS | PARTIAL | NOT RUN | FAIL |
|---|---:|---:|---:|---:|---:|
| P（环境与通道） | 6（P1–P5、P7） | 6 | 0 | 0 | 0 |
| L（三层链路） | 3 | 3 | 0 | 0 | 0 |
| S（关停与残留） | 7 | 7 | 0 | 0 | 0 |
| **合计** | **16** | **16** | **0** | **0** | **0** |

---

## 4. 批次判定（run1 / run2）

| 批次 | 判定 | 说明 |
|---|---|---|
| **run1** | **FAIL** | 根因：服务在前台工具调用内启动，调用结束即被回收 → Python 先死 → Java 启动恢复连接被拒 → `ready=false`。**属进程管理错误，非产品缺陷**；证据 `.tmp/phase-5-b/`（33 文件）原样保留 |
| **run2** | **PASS** | 改用持久后台作业 + 双身份四元组后，16 项全部通过 |

**阶段最终判定：PASS**（以 run2 为准，run1 的 FAIL 作为历史过程保留）

---

## 5. 未验证 / 不可确认项

| 编号 | 项 | 状态 | 原因 |
|---|---|---|---|
| UV-1 | 隔离数据库连接路径的**直接**证明 | **不可确认** | 命令行不可读（`Get-CimInstance Win32_Process` → Access denied）；仅间接证据链，`direct_proof_obtained=false` |
| UV-2 | 进程父子树结构 | **不可确认** | `TreeIntrospection=UNAVAILABLE` |
| UV-3 | 磁盘剩余空间 | **NOT RUN** | 沙箱 WMI 返回空 |
| UV-4 | `spring.servlet.multipart.location` 实效 | **NOT RUN** | 无上传，无从验证 |
| UV-5 | 文档业务写操作 | **NOT RUN** | 属 5-B-1 范围 |
| UV-6 | 问答链路 | **NOT RUN** | 属 5-C 范围 |
| UV-7 | Ollama 冷启动对该链路的影响 | **NOT RUN** | 本阶段未发真实问答 |

---

## 6. 判定结论

**PHASE 5-B-0：PASS**

**但必须同时记住三条限定**：

1. 该 PASS 只覆盖「**通道可用 + 数据零污染 + 关停完整**」，**不覆盖任何业务功能**（文档、问答均未测）；
2. 该 PASS 建立在 run2 之上，**run1 曾 FAIL**，两者属同一阶段的两个批次，不得只引用后者；
3. UV-1、UV-2 属**环境限制下的不可确认**，任何"已直接证明隔离库被使用"的表述均属越界。

---

## 7. 文件完整性记录

| 项 | 值 |
|---|---|
| 相对路径 | `docs/PHASE-5/PHASE-5-B0-ACCEPTANCE-RESULT.md` |
| 操作类型 | **新建（历史补录）** |
| 字节数 / 行数 / SHA-256 | 见《PHASE-5-DOCUMENT-INVENTORY-AND-CLOSEOUT》§3 |
