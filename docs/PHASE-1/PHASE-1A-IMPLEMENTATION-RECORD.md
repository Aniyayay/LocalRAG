# LocalRAG 项目工程实施记录

## Phase 1-A：项目目录初始化与独立 Python 环境配置

**项目名称：** 基于检索增强生成（RAG）的本地知识库智能问答系统设计与实现

**项目代号：** LocalRAG

**阶段编号：** Phase 1-A

**阶段状态：** PASS

**完成日期：** 2026 年 12 月 4 日

**项目根目录：** `<PROJECT_ROOT>`

---

# 一、阶段概述

Phase 1-A 是 LocalRAG 毕业设计项目的第一个实际工程实施阶段。

本阶段的主要任务是建立独立的项目目录，并配置专属于该项目的 Python 虚拟环境，为后续 RAG 后端开发、本地大模型接入、文档解析和向量检索等工作准备基础运行环境。

本阶段遵循以下工程原则：

1. 项目独立：毕业设计与 DSH、Project SELF 及其他开发项目分离。
2. 环境隔离：使用独立 Python 虚拟环境，不继承 Anaconda base 中的第三方包。
3. 最小变更：只执行本阶段明确批准的操作。
4. 安全优先：遇到权限或环境异常时停止，不擅自扩大操作范围。
5. 可验证：通过解释器路径、Python 版本、pip 状态和依赖隔离情况确认实施结果。

最终完成了项目目录创建、Python 虚拟环境初始化及 pip 修复，Phase 1-A 正式通过。

# 二、项目目录规划

## 2.1 目录选择

经过项目管理和磁盘布局讨论，决定将毕业设计独立存放在 D 盘的专用目录中。

最终确定：

`<PROJECT_ROOT>`

选择该路径的原因：

- 与现有 DSH 工程目录分离。
- 与 Project SELF 的个人数据和开发文件分离。
- 便于独立管理毕业设计源码、模型、知识库和实验数据。
- 便于后续 Git 版本管理、项目备份和便携式部署。
- 为论文、实验记录和答辩材料保留统一的存放位置。

原先讨论过的路径：

`<DEV_ENV>\deepSeek\localrag`

最终不再采用，也没有在本阶段创建或迁移该目录。

## 2.2 项目目录结构

本阶段只创建项目根目录及 Python 虚拟环境，没有提前生成业务源码。

后续规划结构如下：

```text
<WORK_ROOT>\
└── LocalRAG\
    ├── frontend\       # Vue 3 前端
    ├── backend\        # FastAPI 后端
    ├── evaluation\     # RAG 实验与评估
    ├── models\         # 本地模型文件
    ├── data\           # 知识库及业务数据
    ├── runtime\        # 运行时文件
    ├── tests\          # 测试代码
    ├── scripts\        # 启动和辅助脚本
    ├── docs\           # 工程文档
    ├── .tmp\           # 本次临时目录，后续按需使用
    └── .venv\          # 独立 Python 虚拟环境
```

上述结构是后续规划，不代表所有目录已经创建。

# 三、Python 环境配置

## 3.1 Python 版本选择

项目采用以下版本选择规则：

1. 优先使用 Python 3.13.5。
2. 如果不可用，再考虑 Python 3.12.6。
3. 两个版本均不可用时停止配置，不自行安装 Python。

实际检查结果：

| 项目        | 结果                              |
| ----------- | --------------------------------- |
| 首选 Python | 3.13.5                            |
| 首选解释器  | `<DEV_ENV>\Anaconda3\python.exe` |
| 备选 Python | 3.12.6                            |
| 最终选择    | Python 3.13.5                     |
| 选择原因    | 首选版本可用，无需回退            |

注意：这里使用 Anaconda 提供的 Python 解释器作为虚拟环境的基础解释器，并不意味着项目运行在 Anaconda base 环境中。

## 3.2 虚拟环境创建

创建命令：

```powershell
<DEV_ENV>\Anaconda3\python.exe -m venv <PROJECT_ROOT>\.venv
```

虚拟环境路径：

`<PROJECT_ROOT>\.venv`

项目实际使用的 Python：

`<PROJECT_ROOT>\.venv\Scripts\python.exe`

虚拟环境配置文件：

`.venv\pyvenv.cfg`

关键配置：

```ini
home = <DEV_ENV>\Anaconda3
include-system-site-packages = false
version = 3.13.5
executable = <DEV_ENV>\Anaconda3\python.exe
```

其中：

`include-system-site-packages = false`

表示该虚拟环境不继承基础 Python 环境中的第三方包。

# 四、首次实施遇到的问题

## 4.1 问题描述

首次创建虚拟环境时，Python venv 的初始化过程返回退出码 1。

虽然虚拟环境目录、解释器和基础结构已经生成，但 pip 没有成功安装。

实际表现：

- `.venv\Scripts\python.exe` 存在。
- `.venv\Scripts\pythonw.exe` 存在。
- `pyvenv.cfg` 存在。
- `Lib\site-packages` 为空。
- `python -m pip --version` 返回 `No module named pip`。

## 4.2 根因调查

通过异常追踪发现，ensurepip 在临时目录清理阶段发生权限异常：

```text
PermissionError: [WinError 5] 拒绝访问
```

异常涉及 DSH 沙箱使用的临时目录：

```text
<USER_HOME>\AppData\Local\Temp\dsh-Yrlu2V\
```

错误发生在 Python 临时目录清理过程中。

当时的证据只能确认清理阶段发生了权限异常，不能完全确认底层权限机制的具体原因。

因此没有将问题武断归因于 Python 版本或 Anaconda 环境本身。

## 4.3 阶段阻塞与处理决策

首次实施后，阶段状态判定为：

`PHASE 1-A — BLOCKED`

经过分析，确定不应直接删除和重建已有虚拟环境，因为：

- Python 解释器已经正常生成。
- 虚拟环境隔离配置正确。
- 基础标准库可以正常使用。
- 问题主要集中在 pip 初始化。

最终选择保留现有 `.venv`，在普通 Windows PowerShell 中修复 pip。

该决策遵循最小变更原则，避免不必要地破坏已经建立的环境。

# 五、pip 修复过程

## 5.1 修复方案

采用以下方法：

1. 保留现有 `.venv`。
2. 在项目目录中创建 `.tmp` 临时目录。
3. 仅在当前 PowerShell 进程中修改 TEMP 和 TMP。
4. 使用虚拟环境自带的 ensurepip 安装 pip。
5. 验证 pip 和 Python 解释器。
6. 检查虚拟环境的第三方包隔离情况。

没有修改系统级环境变量。

## 5.2 临时目录配置

```powershell
$Project = "<PROJECT_ROOT>"
$Venv = Join-Path $Project ".venv"
$Python = Join-Path $Venv "Scripts\python.exe"
$TempDir = Join-Path $Project ".tmp"

$env:TEMP = $TempDir
$env:TMP = $TempDir
```

临时目录：

`<PROJECT_ROOT>\.tmp`

该环境变量调整仅作用于当前 PowerShell 进程，不是系统级配置变更。

## 5.3 pip 安装

执行命令：

```powershell
& $Python -m ensurepip --default-pip
```

实际返回：

```text
Looking in links:
<PROJECT_ROOT>\.tmp\tmpeagm5z00

Processing pip-25.1.1-py3-none-any.whl

Installing collected packages: pip

Successfully installed pip-25.1.1
```

pip 安装成功。

## 5.4 pip 验证

执行：

```powershell
& $Python -m pip --version
```

实际返回：

```text
pip 25.1.1 from
<PROJECT_ROOT>\.venv\Lib\site-packages\pip
(python 3.13)
```

验证结果表明 pip 安装在项目独立虚拟环境中，而不是 Anaconda base 环境中。

# 六、虚拟环境独立性验证

## 6.1 Python 解释器验证

执行：

```powershell
& $Python -c "import sys; print('Python:', sys.version); print('Executable:', sys.executable); print('Prefix:', sys.prefix); print('Base prefix:', sys.base_prefix)"
```

实际输出：

```text
Python:
3.13.5 | packaged by Anaconda, Inc.
64 bit (AMD64)

Executable:
<PROJECT_ROOT>\.venv\Scripts\python.exe

Prefix:
<PROJECT_ROOT>\.venv

Base prefix:
<DEV_ENV>\Anaconda3
```

由此确认：

- 当前解释器是项目虚拟环境中的 Python。
- `sys.prefix` 指向 LocalRAG 的 `.venv`。
- `sys.base_prefix` 指向基础 Python 安装目录。
- 两者不同，虚拟环境正常生效。

## 6.2 第三方依赖隔离验证

在虚拟环境中检查以下模块：

```python
numpy
torch
faiss
fastapi
pandas
```

实际结果：

| 模块    | 检查结果 |
| ------- | -------- |
| numpy   | isolated |
| torch   | isolated |
| faiss   | isolated |
| fastapi | isolated |
| pandas  | isolated |

以上模块均无法从当前虚拟环境中直接导入，说明虚拟环境没有继承 Anaconda base 中的这些第三方包。

这验证了项目 Python 环境的基本隔离性。

# 七、最终验收结果

| 验收项目      | 验收标准             | 实际结果 | 状态 |
| ------------- | -------------------- | -------- | ---- |
| 项目根目录    | 正确创建             | 已创建   | PASS |
| Python 版本   | 3.13.5 或备选版本    | 3.13.5   | PASS |
| 虚拟环境      | 独立创建             | 已创建   | PASS |
| Python 解释器 | 路径指向项目 `.venv` | 正确     | PASS |
| Python 运行   | 可以正常执行         | 正常     | PASS |
| pip 安装      | pip 可以使用         | 25.1.1   | PASS |
| 环境隔离      | 不继承 base 第三方包 | 验证通过 | PASS |
| 系统环境变量  | 不修改系统级配置     | 未修改   | PASS |
| DSH 配置      | 不修改 DSH           | 未修改   | PASS |
| Ollama        | 不操作现有服务       | 未触碰   | PASS |
| 第三方依赖    | 不提前安装           | 未安装   | PASS |

**最终阶段状态：**

`PHASE 1-A — PASS`

完成时间：2026 年 12 月 4 日。

# 八、变更与副作用登记

## 8.1 项目内变更

本阶段实际创建或生成：

- `<WORK_ROOT>`
- `<PROJECT_ROOT>`
- `<PROJECT_ROOT>\.venv`
- `.venv\pyvenv.cfg`
- `.venv\.gitignore`
- `.venv\Scripts\python.exe`
- `.venv\Scripts\pythonw.exe`
- `.venv\Lib\site-packages\` 中的 pip 安装文件
- `<PROJECT_ROOT>\.tmp`

## 8.2 项目外副作用

首次 DSH 沙箱执行期间，ensurepip 清理失败，留下两个临时目录。

这两个目录位于 DSH 沙箱临时区域，不在 LocalRAG 项目目录中。

本阶段没有授权清理它们，因此保留原状，不对其执行删除操作。

## 8.3 未发生的变更

本阶段没有：

- 修改 DSH 配置、插件和依赖。
- 修改 Anaconda base 的第三方包。
- 修改系统 PATH、系统级 TEMP/TMP 或注册表。
- 修改 Ollama。
- 下载或更新任何大模型。
- 安装任何项目第三方依赖。
- 修改 Project SELF 的文件或数据库。
- 修改其他毕业设计项目。

# 九、工程经验与阶段总结

本阶段虽然只完成了目录和 Python 环境初始化，但解决了几个重要的工程问题。

### 9.1 明确项目边界

通过独立项目目录和虚拟环境，使毕业设计具备独立运行、维护、备份和交付的基础。

### 9.2 验证环境隔离

不再仅仅依赖虚拟环境创建成功这一表面结果，而是通过解释器路径、`sys.prefix`、`sys.base_prefix` 和第三方模块可见性进行验证。

### 9.3 建立异常处理机制

首次执行失败后，没有通过删除目录、重装 Python 或修改全局配置来强行解决问题，而是保留现场、分析原因，并选择最小范围的修复方案。

### 9.4 保持项目环境可控

通过独立 `.venv`，后续安装 FastAPI、FAISS、Embedding 相关依赖时，可以单独管理版本，不影响其他 Python 项目。

### 9.5 为后续开发做好准备

目前已经具备开展后续技术验证的基础 Python 环境，但还没有验证本地大模型、Embedding 模型或 RAG 检索流程。

因此，不能将本阶段的完成理解为整个开发环境已经全部准备就绪。

# 十、下一阶段计划

下一阶段为：

**Phase 1-B：本地大模型推理验证**

主要工作：

1. 检查本机 Ollama 安装和运行情况。
2. 检查已有模型。
3. 检查 GPU 和显存状态。
4. 使用现有模型执行中文问答。
5. 记录推理耗时和资源使用情况。
6. 根据实际测试结果确定 LocalRAG 的本地模型方案。

Phase 1-B 与 Phase 1-A 相互独立。

本阶段完成并不代表下一阶段已自动执行。后续操作仍需按照明确的授权范围进行。

---

**文档结论**

LocalRAG 项目 Phase 1-A 已完成。

项目拥有独立根目录、Python 3.13.5 虚拟环境和可正常工作的 pip 25.1.1，且通过了基本隔离性验证。

本阶段正式验收结果为：

`PHASE 1-A — PASS`

文档用途：项目工程过程记录、开发过程追溯、毕业设计实施材料及后续论文整理依据。
