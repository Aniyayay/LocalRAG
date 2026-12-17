# PHASE 6-E-1 实施报告：部署问题修复（单代理顺序执行）

- 阶段：PHASE 6-E-1（工作流 A 恢复执行，**单代理**，未创建任何子代理；B/C 未恢复）
- 日期：2026-12-15
- 范围（用户授权）：① VC++ Runtime 依赖诊断（只诊断，不安装系统运行库）；② PowerShell 启动器空格路径参数引用缺陷修复；③ Java 配置 BOM 读取修复；④ 相关测试与进程保护回归
- 执行方式：**全部修改在隔离工作副本中进行**；正式便携包 `LocalRAG-Portable\` 未覆盖；正式数据未清理；未操作 Ollama；未启动其他项目服务
- 结论：**范围内 PASS**（两项缺陷已修复并验证；VC 诊断已完成但"干净 Windows 无 VC 运行库"的行为 **NOT TESTED**）

---

## 一、结论摘要

| 项 | 状态 | 说明 |
| --- | --- | --- |
| R-4 启动器空格路径参数引用缺陷 | **已修复并实测通过** | 含空格路径隔离根：启动 28 PASS / 0 FAIL（含 Java 就绪、首页五项、停止干净） |
| R-6 Java 配置 BOM 读取缺陷 | **已修复（单元测试通过）** | `mvn -o -B test`：357 项全绿（新增 5 项 BOM 测试）；**端到端需 E-2 重打包后复验** |
| R-1 VC++ 运行库缺口诊断 | **已完成诊断（未修复）** | 新增发现 `msvcp140_atomic_wait.dll`；确认共 3 个 VC 组件需要处理；干净机行为 **NOT TESTED** |
| 进程归属与停止保护回归 | **PASS** | 16 PASS / 0 FAIL（占位进程，真实 Ollama 全程未触碰） |
| Ollama mock 回归 | **PASS** | 72 PASS / 0 FAIL |

---

## 二、修复一：启动器 PowerShell 空格路径参数引用（R-4）

### 2.1 缺陷

`LocalRAG-Portable\app\launcher\localrag.ps1`（原始 55,338 B / 1,125 行 / `AC33D74BE11830A0…`）用
`Start-Process -ArgumentList $args`（**数组**）传参。PowerShell 会把数组元素以**单个空格拼接后原样**交给子进程，**不替任何元素加引号**。因此便携根路径含空格时：

- `-jar <jar>` 被截断 → Java 报 `Error: Unable to access jarfile <被截断的部分>`；
- `--localrag.database.path=<绝对路径>`、`--localrag.documents.storage-path=<路径>`、`--localrag.config.path=<路径>` 同样被截断；
- 温和停止助手 `powershell.exe … -File <localrag.ps1 绝对路径>` 也会被截断。

**复现证据（实测，隔离根）**：Java stderr 原文
`Error: Unable to access jarfile D:\GraduationProject\LocalRAG\.tmp\phase-6-e-1-workspace\test`
（`test root 含空格` 在空格处被截断），启动器状态 `FAILED` / `lastError=Java 未就绪`。

### 2.2 修复方案

新增一个统一引用函数，并对三处调用点加引号（**只改 `patched\localrag.ps1` 副本**）：

```powershell
function Quote-ProcArg([string]$Value) {
    if ($null -eq $Value) { return '""' }
    if ($Value -notmatch '[\s"]') { return $Value }
    $escaped = $Value -replace '(\\*)"', '$1$1\"'
    return '"' + $escaped + '"'
}
```

1. `Start-JavaService`：先把参数收集到 `$argTokens`，再逐个过 `Quote-ProcArg`：

```powershell
    $argTokens = @(
        '-jar', $jar,
        ("--server.port=$Port"),
        '--server.address=127.0.0.1',
        ("--localrag.database.path=" + (Join-Path $script:DataDir 'localrag.db')),
        ("--localrag.documents.storage-path=" + (Join-Path $script:DataDir 'uploads')),
        ("--localrag.internal-ai.base-url=http://127.0.0.1:$PyPort"),
        ("--localrag.config.path=" + $script:ConfigFile)
    )
    $args = @($argTokens | ForEach-Object { Quote-ProcArg ([string]$_) })
```

2. `Stop-RecordSafely` 的温和停止助手：`-File', (Quote-ProcArg $helper),`
3. `Invoke-OllamaShutdown` 的温和停止助手：`-File', (Quote-ProcArg $PSCommandPath),`

**设计取舍**：

- 只对"含空白或双引号"的参数加引号（不含空白的原样返回），避免无谓改变既有命令行，方便与旧日志对比；
- 没有改 Python 的参数（`-m uvicorn …` 无任何路径参数，`PYTHONPATH` 走环境变量，`-WorkingDirectory` 不受引号影响）；
- 没有改 `start.bat` / `stop.bat`（`%~dp0` 已加引号，无问题）；
- `-File` 助手的退出码协议（0/4/2/3/5/10）与 `signal -TargetPid` 参数顺序未变；
- 保持 **UTF-8 BOM**（PS 5.1 读含中文脚本必需），语法经 `Parser::ParseFile` 校验 **0 错误**。

### 2.3 结果

| | 改动前 | 改动后 |
| --- | --- | --- |
| `.tmp\phase-6-e-1-workspace\patched\localrag.ps1` | 55,338 B / 1,125 行 / `AC33D74BE11830A0…` | **57,839 B / 1,144 行 / `6207D3D86A87A2BB33A5C74DEFDDD7E832053FE05532A2B943DD4247C096210F`** |

**端到端实测（含空格路径隔离根）**：启动 18.1 s 成功、`状态 READY`、`Java 就绪（index ready=true）`、首页五项通过、`/api/index/status ready=true`、`/api/ollama/status` 正常、停止 19.1 s 干净（**未使用强制终止**）、端口释放、记录清空 → **28 PASS / 0 FAIL**；无空格路径回归同样 **28 PASS / 0 FAIL**（详见测试报告）。

---

## 三、修复二：Java 配置文件 BOM 读取（R-6）

### 3.1 缺陷

`OllamaConfigStore` 三处读取都用
`Files.newBufferedReader(configPath, UTF_8)` + `Properties.load(Reader)`；而 `Properties.load(Reader)`
**不剥 UTF-8 BOM**（U+FEFF 不是 Java 空白字符），带 BOM 的 `config\localrag.properties` 会把首行键名读成
`\uFEFFlocalrag.ollama.base-url` → 该键被忽略。启动器侧（PowerShell `Read-LauncherConfigFile`）会剥 BOM，
两侧口径不一致：启动器读到、Java 读不到。

### 3.2 修复

新增私有方法并让三处读取统一走它（写入仍保持"扁平 key=value、UTF-8 **无 BOM**"）：

```java
    private String readConfigText() throws IOException {
        String text = Files.readString(configPath, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text;
    }
```

- `persistModel(...)` 读旧值：`propertiesToWrite.load(new StringReader(readConfigText()))`
- `readPersistedModel()`：`propertiesRead.load(new StringReader(readConfigText()))`
- `readFileSnapshot(...)`：`propertiesRead.load(new StringReader(readConfigText()))`
- `import java.io.Reader;` → `import java.io.StringReader;`（原 `Reader` 已无引用）

**既有语义未变**：非法值仍报错并回退默认、同层 MODE/ENABLED 冲突仍报错、其他键仍保留、`renderFlat` 输出格式未动。

### 3.3 新增测试（`java-backend\src\test\java\com\localrag\service\OllamaConfigStoreBomTest.java`，5 项）

1. `bomPrefixedFileIsReadLikePlainOne` — 带 BOM 配置的 base-url / model / proxy-mode 均按 `file` 来源生效且 `valid=true`
2. `plainFileBehaviourUnchanged` — 无 BOM 行为不变
3. `readPersistedModelHandlesBom` — 带 BOM 文件能读回模型键
4. `persistModelPreservesOtherKeysFromBomFile` — 保存后保留 `base-url`/`proxy-mode`、模型更新、**写回文件不带 BOM**
5. `invalidProxyModeInBomFileStillReported` — BOM 文件里的非法值仍被报告并回退默认

### 3.4 结果与限制

- `mvn -o -B test` → **Tests run: 357, Failures: 0, Errors: 0, Skipped: 1, BUILD SUCCESS**（基线 352 + 新增 5）。
- **未做 `mvn package`**：便携包里的 jar 仍是 `C6821B1B371ECE9C…`（未含本次 Java 修复）。→ **E-2 必须执行 `mvn -o -B -DskipTests clean package` 重新打包并把新 jar 装入便携包**，之后才能对 BOM 修复做端到端验证。
- 因此"BOM 修复的端到端行为"当前只能标 **PARTIAL（单元测试覆盖；打包产物未验证）**。

| | 改动前 | 改动后 |
| --- | --- | --- |
| `java-backend\src\main\java\com\localrag\service\OllamaConfigStore.java` | 20,191 B / 457 行 / `48499805DEDE0D1B…` | **20,832 B / 473 行 / `D20CE9B91FD552D86A488EDFF14FD5DCA82861193626EAB41FD27BCE672AF6AE`** |
| `java-backend\src\test\java\com\localrag\service\OllamaConfigStoreBomTest.java` | — | **5,487 B / 121 行 / `FB7AF8FC98206D619D647EF7A51567D3E5F2FE5A7C4B9FD0C8F283F1F42337B2`**（新增） |

---

## 四、R-1 VC++ Runtime 依赖诊断（只诊断，不安装）

### 4.1 方法

只读解析 PE 导入表（自写 PowerShell 解析器，未执行任何被扫描文件），扫描
`runtime\python` 下所有 `*.dll`/`*.pyd`（<350 MB）与 `runtime\java\bin\*`，共 **161 个二进制**；
把导入的 DLL 名与①便携包内 179 个可执行/DLL 文件集合、②Windows 10/11 自带系统 DLL 白名单
（`kernel32.dll`、`advapi32.dll`、`ws2_32.dll`、`api-ms-win-*` 等）比对，输出"既不在包内、
也不是系统 DLL"的清单，以及"包内有但不在导入方同目录"的清单。

### 4.2 结果：**便携包完全缺失的 VC 组件（3 项需要处理）**

| DLL | 导入方 | 类别 | 影响 |
| --- | --- | --- | --- |
| `vcruntime140_threads.dll` | `torch\lib\torch_cpu.dll` | VC++ 运行库（VS2019+） | `import torch` 可能失败 → BGE 无法加载 → Python 服务不就绪 |
| `msvcp140_atomic_wait.dll` | `torch\lib\torch_python.dll` | VC++ 运行库（VS2019+）**本轮新增发现** | 同上（torch 的 Python 绑定） |
| `msvcp140.dll` | `torch\lib\c10.dll`、`torch\lib\torch_cpu.dll`、`pymupdf\mupdfcpp64.dll`、`pymupdf\_mupdf.pyd`、`pymupdf\_extra.pyd`、`faiss\faiss.dll`、`faiss\_swigfaiss.pyd` | VC++ 运行库 | 包内**存在**两份副本（`runtime\java\bin\msvcp140.dll`、`faiss_cpu.libs\msvcp140.dll`），但**都不在 torch / pymupdf 的 DLL 搜索路径上** → 这两处仍依赖 System32 |

### 4.3 结果：**随包提供且已就位（不构成风险）**

| DLL | 位置 | 导入方 | 为什么够用 |
| --- | --- | --- | --- |
| `vcruntime140.dll` | `runtime\python\`（python.exe 同目录）、`runtime\java\bin\` | 75 个二进制 | Windows 加载器先找 **exe 所在目录**，python.exe 与 java.exe 各自同目录都有 |
| `vcruntime140_1.dll` | 同上 | 14 个二进制 | 同上 |
| `msvcp140.dll` / `vcomp140.dll` / `vcruntime140_1.dll` | `faiss_cpu.libs\` | `faiss\faiss.dll`、`faiss\_swigfaiss.pyd` | faiss wheel 通过 `faiss_cpu.libs` **私有目录**加载（`os.add_dll_directory`），不依赖 System32 |
| `msvcp140-<hash>.dll` / `libscipy_openblas64_*.dll` | `numpy.libs\` | numpy 自身 | 同样走私有 `.libs` 目录 |

### 4.4 结论

- **干净 Windows（未装 VC++ 2015-2022 x64 运行库）上，`import torch` 与 `import pymupdf` 很可能抛 `ImportError: DLL load failed`**；
  `import faiss` 因自带私有副本**预计不受影响**。
- 该结论是**静态推断**（PE 导入表 + 开发机 System32 对照：本机 `msvcp140.dll`、`vcruntime140.dll`、`vcruntime140_1.dll`、`vcruntime140_threads.dll` 均存在 → 开发机能跑）；
  **没有干净机可测 → 干净机行为标 NOT TESTED**。
- 6-B-2 T10 的 **PARTIAL 结论保持有效**（新增了一个缺失项 `msvcp140_atomic_wait.dll`，并把"谁需要 `msvcp140.dll`"精确到 7 个二进制）。

### 4.5 三方案对比（未实施，供决策 Q1）

| 方案 | 做法 | 优点 | 风险/成本 |
| --- | --- | --- | --- |
| **A. 安装前置要求** | 发布说明写明"需安装 Microsoft VC++ 2015-2022 x64 运行库" | 不改包、无再分发许可问题、体积不变 | 目标机需要管理员安装、需要联网/带安装包；不符合"解压即用"的理想 |
| **B. 随包补齐 DLL** | 把 `msvcp140.dll`、`vcruntime140_threads.dll`、`msvcp140_atomic_wait.dll` 复制进 `runtime\python\`（python.exe 同目录即可被所有 `.pyd`/`torch\lib` 等通过 exe 目录搜索到） | 干净机真正"解压即用" | 需确认可再分发许可（Microsoft 允许随应用分发 VC 运行库 DLL，通常取自 redist 安装目录的 `System32` 同名文件）、版本需与 torch 编译一致、需重跑 6-B-2 T10 与干净机验收 |
| **C. 先实测再定** | 先用干净 Win10/11 VM（无 redist）跑一次 `python -c "import torch, pymupdf"`，以实测为准 | 结论最可靠、不浪费工作量 | 需要干净机（属 E-4 范围） |

**建议**：先做 C（成本最低、结论最硬），若确认失败再按 B 补齐（B 比 A 更符合便携目标）。**本轮不做任何修复。**

---

## 五、本轮明确未做 / 未验证的清单

| 项 | 状态 | 说明 |
| --- | --- | --- |
| 把修复装入正式便携包 `LocalRAG-Portable\` | **未做**（E-2 范围） | 便携包 `app\launcher\localrag.ps1` 仍是 `AC33D74B…`；jar 仍是 `C6821B1B…` |
| `mvn clean package` 重打包 | **未做**（避免并行/越界产生新 jar 覆盖风险） | Java BOM 修复只在源码 + 单元测试层面验证 |
| BOM 修复的端到端验证 | **NOT TESTED** | 需 E-2 重打包后复验 |
| 干净 Windows 上 `import torch/pymupdf` 实测 | **NOT TESTED** | 无干净环境 |
| 安装/卸载系统运行库、修改系统代理 | **未做** | 授权禁止 |
| 启动/关闭/改配置真实 Ollama（PID 3960） | **未做** | 授权禁止；全程使用不可达地址 `http://127.0.0.1:1` + `-OllamaDecision skip` |
| 中文路径实测 | **未做** | 本轮只验证"含空格路径"；中文路径仍属未确认（6-E-0 R-14） |
| 模型切换端到端、真实 OWNED 启停 | **未做** | 需单独授权 |
| 便携包残留清理（tmp/logs/pycache/db 测试残留） | **未做** | 属 E-2（Q5） |
| 进入 E-2/E-3/E-4 | **未进入** | 按要求停在本阶段 |

---

## 六、本轮改动与新建文件（完整清单）

**修改（1 个源码文件）**

| 文件 | 改动前 | 改动后 |
| --- | --- | --- |
| `java-backend\src\main\java\com\localrag\service\OllamaConfigStore.java` | 20,191 B / 457 行 / `48499805DEDE0D1BF3E5A576F6C71A900A433F7C0C78A0A1102C6F12A3AA070D` | 20,832 B / 473 行 / `D20CE9B91FD552D86A488EDFF14FD5DCA82861193626EAB41FD27BCE672AF6AE` |

**修改（隔离工作副本内的启动器，交付物，等 E-2 装入便携包）**

| 文件 | 改动前 | 改动后 |
| --- | --- | --- |
| `.tmp\phase-6-e-1-workspace\patched\localrag.ps1` | 55,338 B / 1,125 行 / `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` | 57,839 B / 1,144 行 / `6207D3D86A87A2BB33A5C74DEFDDD7E832053FE05532A2B943DD4247C096210F` |

**新建**

| 文件 | 字节 / 行数 / SHA-256 |
| --- | --- |
| `java-backend\src\test\java\com\localrag\service\OllamaConfigStoreBomTest.java` | 5,487 / 121 / `FB7AF8FC98206D619D647EF7A51567D3E5F2FE5A7C4B9FD0C8F283F1F42337B2` |
| `.tmp\phase-6-e-1-workspace\tests\ollama-lifecycle-mock-tests.ps1`（复制并改路径） | 13,168 / 233 / `8F71144CB84076A9A7003A96318E6C844DA81D72B0FB59290800A57A3BF7697D` |
| `.tmp\phase-6-e-1-workspace\tests\verify-ownership-scenario3.ps1`（复制并改路径） | 9,492 / 162 / `8525F565CC3A8214B19CDCC50196EE71B328BCED777EF2905D2A625523F748B6` |
| `.tmp\phase-6-e-1-workspace\test-output\fix-space-*`、`fix-plain-*` | 本轮验证证据（启动/停止 stdout、服务日志副本、summary） |

**修改（既有验证脚本，属工作区内部工具）**

| 文件 | 改动 | 现状 |
| --- | --- | --- |
| `.tmp\phase-6-e-1-workspace\scripts\02-launcher-cycle.ps1` | 修 `$home` 只读变量 → `$homeResp`；首页检查改用新增的 `Get-Text`（HTML 不能用 `ConvertFrom-Json`） | 14,754 B / 248 行 / `03E03D6BE992850193D853B57AABB2CD285463A9D8F21F23B1870D0C0504922D` |

**未改动（复核一致）**：`LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar` `C6821B1B…`、便携 `localrag.ps1` `AC33D74B…`、便携 `ollama-lifecycle.ps1` `5920D64B…`、便携库 `5BB0AD10…`、正式库 `5F68915E…`、`schema.sql` `17AD25DA…`、`application.properties` `135992A5…`、`pom.xml` `12AF32ED…`、便携包文件数 24,173、便携 `config\` 仍不存在。

---

## 七、给 E-2 的交接清单（尚未执行）

1. `Copy-Item .tmp\phase-6-e-1-workspace\patched\localrag.ps1 → LocalRAG-Portable\app\launcher\localrag.ps1`（覆盖前先备份现有 `AC33D74B…`）。
2. `cd java-backend; mvn -o -B -DskipTests clean package`（**必须带 `clean`**，否则 `target\classes\static` 会残留旧哈希静态资源）。
3. 把新 jar 复制到 `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar`，核对 jar 内静态资源仍为 9 个、无旧哈希文件名。
4. 清理发布残留（Q5）：`tmp\` 10.2 MB、`logs\` 19 个 6-C 文件、`app\python\backend\__pycache__` 19 个 `.pyc`、`data\` 内 6-C 测试文档与 DB 行（**需授权**）。
5. 清理后重算全部哈希并更新 `PHASE-6-E-0-PORTABLE-INVENTORY-AND-SHA256.md` 的对照表。
6. 打包后复验 BOM 修复端到端（构造带 BOM 的 `config\localrag.properties`，看 `/api/ollama/status` 的 `baseUrlSource` 是否为 `file`）。

---

## 八、本轮踩坑记录（供后续参考）

1. **`edit` 工具会破坏"UTF-8 BOM + 中文"的 `.ps1` 文件**：第一次改 `patched\localrag.ps1` 后 BOM 丢失、中文变乱码、行被合并（168 个语法错误）。已从 `patched\localrag.ps1.orig` 完整还原（SHA 校验一致），改用「PowerShell 读全文 → 字符串替换 → `UTF8Encoding($true)` 写回 + `Parser::ParseFile` 校验」的流程。**后续修改含中文的 PS1 一律走该流程，不要用 `edit`/`write` 工具。**
2. **`Set-Content`/`WriteAllText` 忘记写 BOM 同样会毁掉脚本**：改 `02-launcher-cycle.ps1` 时用了 `UTF8Encoding($false)`，立刻恢复成 21 个语法错误；再次写回 `$true` 修正。
3. **`$home` 是只读自动变量**：A 的验证脚本曾用 `$home = Get-Json …` 导致该检查空跑（首轮 26 PASS / 1 FAIL），已改名 `$homeResp`。
4. **`$r` / `$R` 大小写不敏感**：协调者脚本里 `$r = Invoke-WebRequest` 覆盖了 `$R`（路径变量），导致一批 `Join-Path` 报错；变量命名要避开只差大小写的组合。
5. **`Get-Json` 不能用于 HTML**：首页 `/` 返回 HTML，`ConvertFrom-Json` 抛异常被 catch 成 `Status=-1`；新增 `Get-Text` 后首页检查恢复 PASS。
6. 本轮**未再出现** A 当时遇到的 `Stop-Process … Access is denied` 与温和停止助手 `-196608`：两次 verify 周期的停止均为「进程已停止（未使用强制终止）」。进一步支持"那是上次受限环境的偶发现象，而非产品缺陷"的判断。
