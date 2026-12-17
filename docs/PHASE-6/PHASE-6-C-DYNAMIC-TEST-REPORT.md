# PHASE 6-C 生命周期动态测试报告

> 阶段：PHASE 6-C
> 结论：**47 项生命周期检查 + 14 项界面/批处理检查 = 61 项全部 PASS，0 项 FAIL**
> 证据文件：
> - `.tmp\phase-6-c-test\logs\phase-6-c-dynamic-test.txt` — 9,681 B / 155 行 / SHA-256 `3326FC1FA18B99C215A71AA3E43FDB109C323BD5CDB26D6C7CDC704B67F32F9A`
> - `.tmp\phase-6-c-test\logs\phase-6-c-ui-test.txt` — 1,376 B / 29 行 / SHA-256 `94AA6BC37078D2F837A63B83B441BE8FFED47E0FD03E3B3E9F51BED7ECA1C6A6`

---

## 1. 测试环境

| 项 | 值 |
| --- | --- |
| 时间 | 2026-12-13（18:02–18:06 生命周期、18:07 界面） |
| 操作系统 | Windows（Windows PowerShell 5.1.26100.9818） |
| 测试根 | `D:\GraduationProject\LocalRAG\.tmp\phase-6-c-test\` |
| 被测制品 | 与便携根**逐字节相同**（`localrag.ps1` `D87AEFBE…`、`start.bat` `FFE3864A…`、`stop.bat` `BBE1A07A…`） |
| 运行时 | junction 复用便携根 `runtime\python`（CPython 3.13.17）与 `runtime\java`（jlink 21.0.8） |
| 数据 | 测试根独立 `data\`（空库从 40,960 B 起建） |
| 环境占用（第三方） | 8080 = `steamwebhelper` PID 23124；11434 = `ollama` PID 24180 |

### 1.1 测试方法说明（重要）

本机测试工具链把每次调用包装为作业对象，**调用结束时回收其全部子进程**。因此 C-1…C-6 必须在**同一次调用内**连续执行，且每一步的真实结果通过独立探针（`netstat`、`Get-Process`、HTTP 请求、`state.json` 解析）即时记录，不依赖"下次调用还在不在"。

真实用户双击时不存在该回收机制，故此项限制**只影响测试组织方式，不影响被测行为**。

---

## 2. C-1 首次启动

执行：双击等价路径 → `start.bat` → `localrag.ps1 start -Headless -NoBrowser`（`-Headless -NoBrowser` 仅为免弹窗、免开浏览器，启动逻辑完全相同）

启动器输出（节选，原文见证据文件）：

```
正在检查便携环境…
便携根目录：D:\GraduationProject\LocalRAG\.tmp\phase-6-c-test
[WARN] 端口 8080 被其他程序占用，跳过（不终止该进程）
端口选定：Python=8001，Java=8081
Python 启动中（launcher PID 27704，端口 8001）
[OK]   Python 就绪（PID 27704，embedding.loaded=true）
Java 启动中（launcher PID 6132，端口 8081）
[OK]   Java 就绪（PID 6132，index ready=true）
正在验证首页身份（D-8 五项）…
[OK]   首页五项全部通过（JS：/assets/index-l5U3xEo_.js）
[OK]   启动完成：http://127.0.0.1:8081/
```

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| 1 | 退出码 = 0 | 0，耗时 **13.5 s** | PASS |
| 2 | 状态文件 status | `READY` | PASS |
| 3 | Python 端口监听且 PID 与记录一致 | `TCP 127.0.0.1:8001 ... LISTENING 27704` = 记录 PID 27704 | PASS |
| 4 | Java 端口监听且 PID 与记录一致 | `TCP 127.0.0.1:8081 ... LISTENING 6132` = 记录 PID 6132 | PASS |
| 5 | Python 进程存活 | True | PASS |
| 6 | Java 进程存活 | True | PASS |
| 7 | 记录路径位于便携根内 | `...\phase-6-c-test\runtime\python\python.exe`、`...\runtime\java\bin\java.exe` | PASS |
| 8 | 首页 D-8 五项 | ①200=True ②CT=True ③app-name=True ④id-app=True ⑤js=True；935 B；`/assets/index-l5U3xEo_.js` | PASS |
| 9 | 访问地址正确 | `http://127.0.0.1:8081/` | PASS |
| 10 | 数据目录独立（未碰正式数据） | 测试根 `data\localrag.db` = 40,960 B | PASS |
| 11 | Ollama 未被触碰 | PID 24180 存活 | PASS |
| 12 | 8080 占用者未被终止 | PID 23124 仍在监听 8080 | PASS |

state.json 中记录的进程身份（节选）：

```json
"python": { "pid": 27704, "name": "python",
            "path": "...\\phase-6-c-test\\runtime\\python\\python.exe",
            "startTicks": 639327524538703836, "port": 8001 },
"java":   { "pid": 6132,  "name": "java",
            "path": "...\\phase-6-c-test\\runtime\\java\\bin\\java.exe",
            "startTicks": 639327524621243872, "port": 8081 }
```

---

## 3. C-2 重复启动

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| 13 | 退出码 = 0 | 0，耗时 **1.0 s** | PASS |
| 14 | 复用同一实例 | instanceId `45220f9845c5482f869d98bf18f1c2d4` 未变 | PASS |
| 15 | 进程 PID 未变 | python=27704、java=6132 均未变 | PASS |
| 16 | 无重复进程 | 本根 python=1、java=1 | PASS |

启动器输出：`[OK] 已有 LocalRAG 实例在运行（Java 端口 8081），复用，不重复启动`

---

## 4. C-3 端口冲突（真实占用：8080）

场景未人为构造——8080 在本机确实被 `steamwebhelper`（PID 23124）占用。

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| 17 | 改用 8081 而非 8080 | javaPort=8081 | PASS |
| 18 | 冲突端口占用者存活 | `TCP 127.0.0.1:8080 ... LISTENING 23124` | PASS |
| 19 | Python 与 Java 端口同步进状态 | pyPort=8001=python.port；javaPort=8081=java.port | PASS |

启动器输出：`[WARN] 端口 8080 被其他程序占用，跳过（不终止该进程）` → `端口选定：Python=8001，Java=8081`

### 4.1 C-3 加强场景（8001 与 8081 同时被占）

用两个独立 `python -m http.server` 占住 8001 与 8081 后启动：

```
[WARN] 端口 8001 被其他程序占用，跳过（不终止该进程）
[WARN] 端口 8080 被其他程序占用，跳过（不终止该进程）
[WARN] 端口 8081 被其他程序占用，跳过（不终止该进程）
端口选定：Python=8002，Java=8088
[OK]   首页五项全部通过（JS：/assets/index-l5U3xEo_.js）
[OK]   启动完成：http://127.0.0.1:8088/
```

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| 42 | 退出码 = 0 | 0，耗时 13.7 s | PASS |
| 43 | Python 改用 8002 | pyPort=8002 | PASS |
| 44 | Java 改用 8088 | javaPort=8088 | PASS |
| 45 | 新端口首页 D-8 五项 | 935 B，JS 200 | PASS |
| 46 | 占位监听进程存活 | 8001 存活=True、8081 存活=True | PASS |
| 47 | 停止退出码 0 | 0，耗时 18.5 s（8002/8088 均释放） | PASS |

---

## 5. C-4 正常停止

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| 20 | 退出码 = 0 | 0，耗时 **18.6 s** | PASS |
| 21 | Java 进程已退出 | 记录 PID 6132 不存在 | PASS |
| 22 | Python 进程已退出 | 记录 PID 27704 不存在 | PASS |
| 23 | 端口 8081 已释放 | 未监听 | PASS |
| 24 | 端口 8001 已释放 | 未监听 | PASS |
| 25 | 状态 STOPPED 且记录清空 | status=`STOPPED`，python/java 均为 null | PASS |
| 26 | Ollama 未被触碰 | PID 24180 存活 | PASS |
| 27 | 8080 占用者存活 | PID 23124 存活 | PASS |
| 28 | 数据库无 journal/wal 残留 | `data\` 仅 `localrag.db` | PASS |

停止顺序与方式（原文）：

```
正在停止 LocalRAG…
Java：停止 PID 6132（身份已核验）
[OK]   Java：进程已停止（未使用强制终止）
[OK]   Java 已停止，端口 8081 已释放
Python：停止 PID 27704（身份已核验）
[OK]   Python：进程已停止（未使用强制终止）
[OK]   Python 已停止，端口 8001 已释放
[OK]   LocalRAG 已停止（未触碰 Ollama 及其他程序）
```

**"先 Java 后 Python"** 顺序得到验证（Java 依赖 Python 内部服务）。

数据库完整性（停止后独立校验）：`PRAGMA integrity_check` = `ok`；表 = `chat_messages, chunks, documents, sqlite_sequence`。

---

## 6. C-5 再次启动

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| 29 | 退出码 = 0 | 0，耗时 **14.2 s** | PASS |
| 30 | 状态 READY | `READY` | PASS |
| 31 | 新实例 | instanceId `6ad5b5019a5e46a683961d5a4c72d38f` ≠ 上一轮 | PASS |
| 32 | 端口重新监听 | py 8001→PID 22748、java 8081→PID 9852，均与记录一致 | PASS |
| 33 | 首页 D-8 五项 | 935 B，JS 200 | PASS |

---

## 7. C-6 重复停止

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| 34 | 第一次停止退码 0 | 0，耗时 **18.7 s** | PASS |
| 35 | 第二次停止退码 0（无危险错误） | 0，耗时 **0.5 s** | PASS |
| 36 | 第二次停止后端口仍空闲 | 8001、8081 均未监听 | PASS |
| 37 | Ollama 仍存活 | PID 24180 存活 | PASS |

第二次停止输出（完整）：

```
正在停止 LocalRAG…
无 Java 记录，跳过
无 Python 记录，跳过
[OK]   LocalRAG 已停止（未触碰 Ollama 及其他程序）
```

即：重复停止是**幂等**的，不产生"找不到进程"之类的危险错误。

---

## 8. 安全测试：伪造状态记录指向他人进程

构造 `state.json`，把 `python` 记录伪造成 Ollama（PID 24180）、`java` 记录伪造成 `steamwebhelper`（PID 23124），随后执行 `stop`：

```
正在停止 LocalRAG…
[WARN] Java：身份核验未通过（进程名不符（记录 java / 实际 steamwebhelper）），不停止
[WARN] Python：身份核验未通过（进程名不符（记录 python / 实际 ollama）），不停止
[WARN] 部分服务未能停止，状态已保留，请查看日志
```

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| 38 | 拒绝停止身份不符的进程 | 退出码 1（明确"未通过、不停止"，不谎报成功） | PASS |
| 39 | Ollama 存活 | PID 24180 存活 | PASS |
| 40 | steamwebhelper 存活 | 8080 仍 `LISTENING 23124` | PASS |
| 41 | 11434 仍在监听 | `TCP 127.0.0.1:11434 ... LISTENING 24180` | PASS |

这是"**不误操作用户的其他程序**"的核心证据：即使状态文件被篡改、或历史记录因 PID 复用而指错对象，启动器也只会拒绝，不会误杀。

---

## 9. 界面与批处理真实路径测试（双击等价）

| # | 检查项 | 实测 | 判定 |
| --- | --- | --- | --- |
| U-1 | `start.bat` 拉起轻量窗口 | 等待 20 s 后窗口标题 **「LocalRAG 已启动」**（窗口进程 PID 30080） | PASS |
| U-2 | 启动后状态 READY | `READY` | PASS |
| U-3 | 启动后端口在用 | python=6868/8001、java=28076/8081 | PASS |
| U-4 | 启动后首页可访问 | 200 / 935 B | PASS |
| U-5 | 关闭窗口后 Python 仍运行 | True | PASS |
| U-6 | 关闭窗口后 Java 仍运行 | True | PASS |
| U-7 | 关闭窗口后首页仍可访问 | 200 | PASS |
| U-8 | 关闭窗口后 8080 占用者存活 | PID 23124 | PASS |
| U-9 | `stop.bat` 拉起结果窗口 | 等待 19.2 s 后窗口标题 **「LocalRAG 停止结果」** | PASS |
| U-10 | 停止后 Python 已退出 | True | PASS |
| U-11 | 停止后 Java 已退出 | True | PASS |
| U-12 | 停止后端口已释放 | 8001/8081/8088 均未监听 | PASS |
| U-13 | 停止后状态 STOPPED | `STOPPED` | PASS |
| U-14 | Ollama 仍存活 | PID 24180 | PASS |

U-1/U-9 同时证明：批处理文件的行尾/编码修正有效（否则批处理会在第一行注释处解析失败），中文窗口标题正常显示。

---

## 10. 汇总

| 测试集 | PASS | FAIL |
| --- | --- | --- |
| 生命周期（含安全与 C-3 加强） | 47 | 0 |
| 界面与批处理真实路径 | 14 | 0 |
| **合计** | **61** | **0** |

测试结束时环境状态：8001 / 8081 / 8088 均未监听；8080 仍为 `steamwebhelper`(23124)；11434 仍为 `ollama`(24180)；测试根 `state.json` 已停止并清空记录。

### 10.1 观察到的非缺陷现象（如实记录）

1. 每次停止后 `data\` 中只有 `localrag.db`，无 `-journal` / `-wal`，`integrity_check=ok`。
2. 停止过程中未观察到 Python 侧的 `Shutting down / Application shutdown complete` 日志，也未观察到 Java 侧的 Spring/JVM 关闭日志，因此**无法确认进程是否执行了收尾钩子**（详见《已知限制》L-4）。可以确认的是：停止全程未使用强制终止，且进程在限期内正常消失、端口正常释放、数据库完整。
3. Python 日志中出现过 `WARNING: Unsupported upgrade request` / `No supported WebSocket library detected`，与本阶段无关（本项目不使用 WebSocket），不影响功能。
