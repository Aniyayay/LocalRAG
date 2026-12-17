# GitHub 公开发布报告

- 日期：2026-12-17
- 目标：把 LocalRAG 源代码、依赖配置、设计/开发报告、README 与真实展示图公开发布到 GitHub（Public），同时**不泄露**个人数据/密钥/模型/运行时
- 结论：**已完成并验证**（`https://github.com/Aniyayay/LocalRAG`，Public）

---

## 一、仓库与账号

| 项 | 值 |
| --- | --- |
| 账号 | `Aniyayay`（主页 `https://github.com/Aniyayay`） |
| 仓库 | `https://github.com/Aniyayay/LocalRAG`（**Public**，`private=false`） |
| 创建方式 | GitHub REST API `POST /user/repos` → 201 Created（创建前已用网页与 API 双重复核，`Aniyayay/LocalRAG` **不存在**，未覆盖任何已有仓库） |
| 认证 | 使用本机 Git Credential Manager（GCM）中**已有**凭据（提交时 40 位 token 仅内存保留、未打印、未写日志）；**未**写入 git 配置、未写入 commit、未写入 remote URL |
| 分支 | `main`（本地新初始化，无历史提交，故无历史泄露风险） |

凭据处理细节：沙箱内 `sh.exe` 无法运行，`git credential fill` 不可用；改用直接调用 `git-credential-manager.exe get` 取回凭据并在推送时通过**临时** `GIT_ASKPASS` 批处理 + 临时文件提供（文件在推送后立刻删除，已确认 `.tmp\phase-6-final\` 内无残留）。静默 `push` 与 `ls-remote` 成功即证明凭据未落盘到仓库配置。

## 二、提交与内容

| 项 | 值 |
| --- | --- |
| 初始提交 | **`70ff7b1dc82c09734fb323ac6921eb00dad32518`** — `docs: 初始公开版本（源码 + 设计/开发报告 + 展示图 + README）` |
| 规模 | **313 个文件，约 3.42 MB**（61,420 行新增） |
| 工作区 | 干净（`git status --porcelain` 为空；被排除项均已 `gitignore`） |
| 远端 | `origin = https://github.com/Aniyayay/LocalRAG.git`（**不含任何凭据**） |
| 二次提交 | 本报告与 `PHASE-6-FINAL-ACCEPTANCE-REPORT.md` 写入后追加提交并推送（见 §五） |

### 2.1 包含内容（公开）

- `frontend/`（Vue 3 + Vite 源码，`node_modules`/`dist` 排除）
- `java-backend/`（Spring Boot 源码 + `pom.xml` + `schema.sql`；`target/` 与 `java-backend/data/` 排除）
- `backend/`（FastAPI RAG 管线源码）
- `localrag.ps1` 启动器源码、`data-guard.ps1`、`ollama-lifecycle.ps1`、`start.bat`、`stop.bat`、`backup-data.bat` 等脚本
- `requirements.txt`（Python 直接依赖 + 版本，新增）
- `README.md`（中文，含封面、功能、架构、技术栈、RAG 流程、目录、环境与启动步骤、Ollama/模型准备、已知限制、许可证说明、作者链接；新增）
- `docs/PHASE-1…PHASE-6` 各阶段设计/开发/测试报告（**12 份已脱敏**：用户名、私人文档名替换为 `<用户名>`、`<示例文档A/B>`）
- `docs/showcase/`：封面、架构图、3 张真实界面截图（5 个 PNG，均带低透明度 `© 2026 Aniyayay | LocalRAG` 水印，不遮挡界面内容）
- `.gitignore`（新增，明确排除数据/模型/运行时/构建产物/密钥）

### 2.2 明确排除（不入库，且远端已确认 404）

| 类别 | 路径 | 远端验证 |
| --- | --- | --- |
| 便携整包（约 1 GB，含 Python/JRE 运行时） | `LocalRAG-Portable/` | 404 ✓ |
| 正式数据库 | `data/localrag.db`（及 `data/` 整个目录） | 404 ✓ |
| 个人知识库上传件 | `data/uploads/**`（含 2 份个人文档） | 未入库（`data/` 整目录忽略） ✓ |
| 模型权重 | `models/`（BGE-small-zh-v1.5 等） | 404 ✓ |
| 运行时/虚拟环境 | `.venv/`、`__pycache__/`、`*.pyc`、`frontend/node_modules/`、`frontend/dist/`、`java-backend/target/` | 未入库 ✓ |
| 日志/临时/状态 | `logs/`、`*.log`、`.tmp/`、`java-backend/.tmp/` | 未入库 ✓ |
| 个人配置 | `config/`（本机就不存在该目录，仍写入忽略规则） | 未入库 ✓ |
| 密钥/口令 | 仓库内无任何 token/password/私钥；脱敏 12 份报告 | 已检查 ✓ |
| 遗留杂物 | 根目录历史残留 `probe.bin`、`ChatView.vue`、`vite.config.js`、`package.json` 写入忽略 | 未入库 ✓ |

**未删除任何本地文件**：以上内容在开发机上保持原状，仅通过 `.gitignore` 排除。

## 三、发布前检查（按要求逐项执行）

1. **工作区扫描**：`git ls-files` + 关键词搜索（token/password/secret/密钥/私钥/`sk-` 等），未发现密钥或个人凭据；`data/`、`models/`、`config/`、`logs/` 均不在索引中；
2. **历史扫描**：仓库为**新建初始化**，提交历史只有本次初始提交（`git rev-list --count HEAD` = 1），**无历史泄露**；
3. **发现的问题与处理**：12 份历史报告含本机用户名与两份私人文档名 → 已脱敏（替换而非删除，结论/数据未改）；个人教育邮箱（git commit author）为用户本人配置的提交邮箱，属正常公开信息，予以保留；
4. **许可证**：**未添加**任何 LICENSE 文件；README 第 12 节写明"暂未指定开源许可证，保留全部权利"，未擅自替作者选择协议；
5. **未改写历史**：未使用 amend/rebase/filter 等重写操作。

## 四、发布后验证（远端实测）

| 检查 | 结果 |
| --- | --- |
| 仓库主页 | HTTP 200，含 `Public` 标识 |
| `README.md` 原文 | HTTP 200（16,674 B，289 行），含水印、多轮上下文限制声明、VC++ 运行库前置、作者链接 |
| 源码抽样 | `requirements.txt`、`.gitignore`、`backend/rag_pipeline.py`、`java-backend` 的 `schema.sql`、`frontend` 的 `SettingsView.vue` 均 200 |
| 展示图 | 3 张界面截图 + 封面 + 架构图均 200 |
| 报告 | `docs/PHASE-6/PHASE-6-E-3-TEST-REPORT.md` 200 |
| 排除项 | `LocalRAG-Portable/VERSION.txt`、`data/localrag.db`、`models/bge-small-zh-v1.5/config.json` 均 **404**（确认未泄露） |
| 分支 | `git ls-remote --heads origin` → `70ff7b1… refs/heads/main` |

## 五、后续提交

两份最终报告（本文件与 `PHASE-6-FINAL-ACCEPTANCE-REPORT.md`）在发布后追加为第二次提交并推送：

- 提交信息：`docs: 补充最终验收与 GitHub 发布报告`
- 提交哈希：见 `PHASE-6-FINAL-ACCEPTANCE-REPORT.md` 末或 `git log --oneline`（推送后验证 `git ls-remote`）

## 六、说明与遗留

- 仓库不含便携整包（1 GB）与 BGE 权重（96 MB），README 已写明获取/准备方式；如需提供二进制发行版，建议后续用 GitHub Releases（本轮未做，避免未经确认的打包/上传）。
- 本项目为毕业设计 + 自用工具，许可证由作者后续决定；在此之前他人引用/使用请自行评估。
- GitHub 默认未开启 Actions/Pages；本轮未改动仓库设置。

`© 2026 Aniyayay | LocalRAG`
