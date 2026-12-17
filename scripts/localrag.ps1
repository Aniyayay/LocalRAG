#Requires -Version 5.1
<#
.SYNOPSIS
    LocalRAG 开发环境控制脚本（start / stop / status）。

.DESCRIPTION
    只管理"由本脚本启动"的 Python / Java / Vite 进程，规则：
      1. 启动前先探测端口：已在本项目正常运行时直接复用，不重启、不接管所有权；
      2. 端口被非本项目进程占用时拒绝启动该服务并报告，不杀任何进程；
      3. 停止时只处理状态文件里记录且身份核验通过的进程，绝不按端口杀进程；
      4. Ollama 只检查、不启动、不关闭、不改配置。

.NOTES
    本脚本不修改任何业务源码 / 配置 / 数据库 / 索引 / 模型。
    状态与日志目录：<项目根>\.tmp\localrag-runner\
#>

[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [ValidateSet('start', 'stop', 'status')]
    [string]$Action = 'status'
)

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

# =====================================================================
# 常量与路径
# =====================================================================
$script:Root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path -LiteralPath (Join-Path $script:Root 'java-backend'))) {
    $script:Root = 'D:\GraduationProject\LocalRAG'
}
$script:StateDir  = Join-Path $script:Root '.tmp\localrag-runner'
$script:StateFile = Join-Path $script:StateDir 'state.json'
$script:LogDir    = Join-Path $script:StateDir 'logs'

$script:PyExe   = Join-Path $script:Root '.venv\Scripts\python.exe'
$script:JarPath = Join-Path $script:Root 'java-backend\target\localrag-backend-0.1.0.jar'
$script:FrontDir = Join-Path $script:Root 'frontend'

# 服务定义：端口、工作目录、镜像名、健康检查地址、依赖顺序
$script:Services = [ordered]@{}
$script:Services['python'] = [pscustomobject]@{
    Label   = 'Python AI 服务'
    Port    = 8001
    WorkDir = $script:Root
    Image   = 'python'
    Url     = 'http://127.0.0.1:8001/internal/health'
    Timeout = 120
}
$script:Services['java'] = [pscustomobject]@{
    Label   = 'Java 后端'
    Port    = 8080
    WorkDir = $script:Root
    Image   = 'java'
    Url     = 'http://127.0.0.1:8080/api/index/status'
    Timeout = 180
}
$script:Services['vite'] = [pscustomobject]@{
    Label   = 'Vite 前端'
    Port    = 5173
    WorkDir = $script:FrontDir
    Image   = 'node'
    Url     = 'http://127.0.0.1:5173/'
    Timeout = 120
}
$script:StartOrder = @('python', 'java', 'vite')
$script:StopOrder  = @('vite', 'java', 'python')

# =====================================================================
# 输出辅助
# =====================================================================
function Write-Title([string]$Text) {
    Write-Host ''
    Write-Host ('=' * 68) -ForegroundColor DarkCyan
    Write-Host (' ' + $Text) -ForegroundColor Cyan
    Write-Host ('=' * 68) -ForegroundColor DarkCyan
}
function Write-Item([string]$Text) { Write-Host ('  ' + $Text) -ForegroundColor Gray }
function Write-Ok([string]$Text)   { Write-Host ('  [OK]   ' + $Text) -ForegroundColor Green }
function Write-Warn2([string]$Text){ Write-Host ('  [WARN] ' + $Text) -ForegroundColor Yellow }
function Write-Err2([string]$Text) { Write-Host ('  [FAIL] ' + $Text) -ForegroundColor Red }

# =====================================================================
# 基础工具
# =====================================================================
function Initialize-Dirs {
    foreach ($d in @($script:StateDir, $script:LogDir)) {
        if (-not (Test-Path -LiteralPath $d)) {
            New-Item -ItemType Directory -Path $d -Force | Out-Null
        }
    }
}

function New-Stamp { return (Get-Date).ToString('yyyyMMdd-HHmmss') }

# 从 netstat 解析某端口当前的 LISTENING 进程 PID（不用 Get-NetTCPConnection，兼容性更好）
function Get-ListenerPid([int]$Port) {
    $rows = & netstat -ano 2>$null
    foreach ($line in $rows) {
        if ($line -notmatch 'LISTENING') { continue }
        $m = [regex]::Match($line, '^\s*TCP\s+\S+:(\d+)\s+\S+\s+LISTENING\s+(\d+)\s*$')
        if (-not $m.Success) { continue }
        if ([int]$m.Groups[1].Value -eq $Port) { return [int]$m.Groups[2].Value }
    }
    return $null
}

function Test-PortListening([int]$Port) { return ($null -ne (Get-ListenerPid -Port $Port)) }

function Wait-PortState([int]$Port, [bool]$ShouldListen, [int]$TimeoutSec) {
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        if ((Test-PortListening -Port $Port) -eq $ShouldListen) { return $true }
        Start-Sleep -Milliseconds 400
    }
    return $false
}

# 读取一个进程的可核验身份（进程可能因权限取不到 Path / StartTime，容错）
function Get-ProcIdentity([int]$ProcId) {
    $p = Get-Process -Id $ProcId -ErrorAction SilentlyContinue
    if ($null -eq $p) { return $null }
    $path = $null
    try { $path = $p.Path } catch { $path = $null }
    $ticks = $null
    try { $ticks = $p.StartTime.ToUniversalTime().Ticks } catch { return $null }
    return [pscustomobject]@{
        Pid        = $p.Id
        Name       = $p.ProcessName
        Path       = $path
        StartTicks = [int64]$ticks
    }
}

# 健康检查：返回 ok / starting / down 三态
function Get-Health([string]$Role) {
    $svc = $script:Services[$Role]
    $resp = $null
    try {
        $resp = Invoke-WebRequest -Uri $svc.Url -UseBasicParsing -TimeoutSec 8
    } catch {
        return [pscustomobject]@{ State = 'down'; Detail = $_.Exception.Message }
    }
    if ($resp.StatusCode -ne 200) {
        return [pscustomobject]@{ State = 'down'; Detail = ('HTTP ' + $resp.StatusCode) }
    }
    switch ($Role) {
        'python' {
            try {
                $json = $resp.Content | ConvertFrom-Json
                if ($json.status -eq 'ok') { return [pscustomobject]@{ State = 'ok'; Detail = 'status=ok' } }
                return [pscustomobject]@{ State = 'starting'; Detail = ('status=' + $json.status) }
            } catch {
                return [pscustomobject]@{ State = 'ok'; Detail = 'HTTP 200' }
            }
        }
        'java' {
            try {
                $json = $resp.Content | ConvertFrom-Json
                if ($json.ready -eq $true) {
                    return [pscustomobject]@{ State = 'ok'; Detail = ('ready=true / recovery=' + $json.recovery_phase) }
                }
                return [pscustomobject]@{ State = 'starting'; Detail = ('ready=' + $json.ready + ' / recovery=' + $json.recovery_phase) }
            } catch {
                return [pscustomobject]@{ State = 'starting'; Detail = 'HTTP 200（响应非预期 JSON）' }
            }
        }
        'vite' {
            # 只判 200 + 页面含项目标志（避免误把别的 dev server 当成本项目）
            if ($resp.Content -match 'id="app"' -or $resp.Content -match '/src/main\.js') {
                return [pscustomobject]@{ State = 'ok'; Detail = 'HTTP 200（页面标志匹配）' }
            }
            return [pscustomobject]@{ State = 'down'; Detail = 'HTTP 200 但页面不是本项目前端' }
        }
        default { return [pscustomobject]@{ State = 'ok'; Detail = 'HTTP 200' } }
    }
}

function Get-OllamaStatus {
    try {
        $r = Invoke-WebRequest -Uri 'http://127.0.0.1:11434/api/tags' -UseBasicParsing -TimeoutSec 6
        return [pscustomobject]@{ Running = $true; Detail = ('HTTP ' + $r.StatusCode) }
    } catch {
        return [pscustomobject]@{ Running = $false; Detail = $_.Exception.Message }
    }
}

# =====================================================================
# 状态文件
# =====================================================================
function New-EmptyState {
    return [pscustomobject]@{
        version   = 1
        root      = $script:Root
        updatedAt = (Get-Date).ToString('o')
        services  = [pscustomobject]@{}
    }
}

function Read-State {
    if (-not (Test-Path -LiteralPath $script:StateFile)) { return (New-EmptyState) }
    try {
        $raw = Get-Content -LiteralPath $script:StateFile -Raw -Encoding UTF8
        if ([string]::IsNullOrWhiteSpace($raw)) { return (New-EmptyState) }
        $obj = $raw | ConvertFrom-Json
        if ($null -eq $obj.services) { $obj | Add-Member -NotePropertyName services -NotePropertyValue ([pscustomobject]@{}) -Force }
        return $obj
    } catch {
        Write-Warn2 ('状态文件损坏，按"无托管进程"处理：' + $_.Exception.Message)
        return (New-EmptyState)
    }
}

function Write-State($State) {
    Initialize-Dirs
    $State.updatedAt = (Get-Date).ToString('o')
    ($State | ConvertTo-Json -Depth 6) | Set-Content -LiteralPath $script:StateFile -Encoding UTF8
}

function Get-Record($State, [string]$Role) {
    if ($null -eq $State.services) { return $null }
    $prop = $State.services.PSObject.Properties[$Role]
    if ($null -eq $prop) { return $null }
    return $prop.Value
}

function Set-Record($State, [string]$Role, $Value) {
    if ($null -eq $State.services) {
        $State | Add-Member -NotePropertyName services -NotePropertyValue ([pscustomobject]@{}) -Force
    }
    $State.services | Add-Member -NotePropertyName $Role -NotePropertyValue $Value -Force
}

function Remove-Record($State, [string]$Role) {
    if ($null -eq $State.services) { return }
    if ($null -ne $State.services.PSObject.Properties[$Role]) {
        $State.services.PSObject.Properties.Remove($Role)
    }
}

# 身份核验：PID 存在 + 进程名一致 + 启动时间一致（±2 秒）+（可选）路径一致
function Test-OwnedRecord($Rec) {
    if ($null -eq $Rec) { return [pscustomobject]@{ Match = $false; Why = '无记录' } }
    $ident = Get-ProcIdentity -ProcId ([int]$Rec.pid)
    if ($null -eq $ident) { return [pscustomobject]@{ Match = $false; Why = '进程已不存在' } }
    if ($ident.Name -ne $Rec.name) {
        return [pscustomobject]@{ Match = $false; Why = ('进程名不符（记录 ' + $Rec.name + ' / 实际 ' + $ident.Name + '），疑似 PID 被复用' ) }
    }
    $delta = [math]::Abs($ident.StartTicks - [int64]$Rec.startTicks)
    if ($delta -gt 20000000) {
        return [pscustomobject]@{ Match = $false; Why = '启动时间不符（疑似 PID 被复用）' }
    }
    if ($Rec.path -and $ident.Path -and ($ident.Path -ne $Rec.path)) {
        return [pscustomobject]@{ Match = $false; Why = ('可执行文件路径不符（记录 ' + $Rec.path + ' / 实际 ' + $ident.Path + '）') }
    }
    return [pscustomobject]@{ Match = $true; Why = '身份一致' }
}

# =====================================================================
# 启动
# =====================================================================
function Test-Prerequisites {
    $problems = @()
    if (-not (Test-Path -LiteralPath $script:PyExe)) {
        $problems += ('找不到项目虚拟环境解释器：' + $script:PyExe)
    }
    if (-not (Test-Path -LiteralPath $script:JarPath)) {
        $problems += ('找不到后端 jar：' + $script:JarPath + '（需先按项目流程构建，本脚本不构建）')
    }
    if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
        $problems += 'PATH 中找不到 java'
    }
    if (-not (Get-Command npm.cmd -ErrorAction SilentlyContinue)) {
        $problems += 'PATH 中找不到 npm.cmd'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $script:FrontDir 'node_modules'))) {
        $problems += ('前端缺少 node_modules：' + (Join-Path $script:FrontDir 'node_modules') + '（需先 npm install，本脚本不安装）')
    }
    return $problems
}

function Start-One([string]$Role, $State, [System.Collections.ArrayList]$StartedThisRun) {
    $svc = $script:Services[$Role]
    $listener = Get-ListenerPid -Port $svc.Port

    # ---- 端口已被占用：判断是复用还是拒绝 ----
    if ($null -ne $listener) {
        $health = Get-Health -Role $Role
        if ($health.State -eq 'ok') {
            $rec = Get-Record -State $State -Role $Role
            if ($null -ne $rec -and (Test-OwnedRecord -Rec $rec).Match) {
                Write-Ok ($svc.Label + ' 已在运行且由本脚本托管（PID ' + $listener + '），直接复用')
            } else {
                Write-Ok ($svc.Label + ' 已在运行（PID ' + $listener + '，非本脚本启动），直接复用、不接管所有权')
            }
            return $true
        }
        if ($health.State -eq 'starting') {
            Write-Item ($svc.Label + ' 端口已监听（PID ' + $listener + '），仍在初始化：' + $health.Detail + '，等待就绪…')
            $deadline = (Get-Date).AddSeconds($svc.Timeout)
            while ((Get-Date) -lt $deadline) {
                Start-Sleep -Seconds 2
                if ((Get-Health -Role $Role).State -eq 'ok') {
                    Write-Ok ($svc.Label + ' 已就绪（PID ' + $listener + '，复用既有进程）')
                    return $true
                }
            }
            Write-Err2 ($svc.Label + ' 端口被占用且长时间未就绪，未接管、未杀进程')
            return $false
        }
        Write-Err2 ($svc.Label + ' 端口 ' + $svc.Port + ' 被非本项目进程占用（PID ' + $listener + '）：拒绝启动，且不会结束该进程')
        return $false
    }

    # ---- 依赖前置检查 ----
    $deps = @()
    switch ($Role) {
        'java' { $deps = @('python') }
        'vite' { $deps = @('java') }
    }
    foreach ($dep in $deps) {
        if ((Get-Health -Role $dep).State -ne 'ok') {
            Write-Err2 ($svc.Label + ' 的依赖 ' + $script:Services[$dep].Label + ' 未就绪，跳过启动')
            return $false
        }
    }

    # ---- 启动进程 ----
    $stamp = New-Stamp
    $outLog = Join-Path $script:LogDir ($Role + '-' + $stamp + '.out.log')
    $errLog = Join-Path $script:LogDir ($Role + '-' + $stamp + '.err.log')
    $launcherPid = $null
    try {
        switch ($Role) {
            'python' {
                $proc = Start-Process -FilePath $script:PyExe `
                    -ArgumentList @('-m', 'backend.internal_api.app') `
                    -WorkingDirectory $script:Root -WindowStyle Hidden `
                    -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
                $launcherPid = $proc.Id
            }
            'java' {
                $javaExe = (Get-Command java -ErrorAction SilentlyContinue).Source
                $proc = Start-Process -FilePath $javaExe `
                    -ArgumentList @('-jar', $script:JarPath) `
                    -WorkingDirectory $script:Root -WindowStyle Hidden `
                    -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
                $launcherPid = $proc.Id
            }
            'vite' {
                $npmExe = (Get-Command npm.cmd -ErrorAction SilentlyContinue).Source
                $proc = Start-Process -FilePath $npmExe `
                    -ArgumentList @('run', 'dev') `
                    -WorkingDirectory $script:FrontDir -WindowStyle Hidden `
                    -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
                $launcherPid = $proc.Id
            }
        }
    } catch {
        Write-Err2 ($svc.Label + ' 启动失败：' + $_.Exception.Message)
        return $false
    }
    [void]$StartedThisRun.Add($Role)
    Write-Item ($svc.Label + ' 启动中（launcher PID ' + $launcherPid + '），等待端口 ' + $svc.Port + ' 就绪…')

    # ---- 等待监听 ----
    if (-not (Wait-PortState -Port $svc.Port -ShouldListen $true -TimeoutSec $svc.Timeout)) {
        Write-Err2 ($svc.Label + ' 在 ' + $svc.Timeout + ' 秒内未监听端口 ' + $svc.Port)
        Write-Item ('日志：' + $outLog)
        if (Test-Path -LiteralPath $errLog) {
            $tail = (Get-Content -LiteralPath $errLog -Tail 8 -ErrorAction SilentlyContinue) -join ' | '
            if ($tail) { Write-Item ('错误日志尾部：' + $tail) }
        }
        return $false
    }

    # ---- 等待健康 ----
    $deadline = (Get-Date).AddSeconds($svc.Timeout)
    $health = $null
    while ((Get-Date) -lt $deadline) {
        $health = Get-Health -Role $Role
        if ($health.State -eq 'ok') { break }
        Start-Sleep -Seconds 2
    }
    if ($null -eq $health -or $health.State -ne 'ok') {
        Write-Err2 ($svc.Label + ' 端口已监听但健康检查未通过（' + $health.Detail + '）')
        Write-Item ('日志：' + $outLog)
        return $false
    }

    # ---- 记录归属：以"监听者 PID"为准（避免记录到启动器壳进程） ----
    $listener = Get-ListenerPid -Port $svc.Port
    $ident = Get-ProcIdentity -ProcId ([int]$listener)
    if ($null -eq $ident) {
        Write-Err2 ($svc.Label + ' 已就绪但无法取得监听进程身份，本次不记录归属（停止时不会关闭它）')
        return $true
    }
    $record = [pscustomobject]@{
        owned       = $true
        pid         = $ident.Pid
        name        = $ident.Name
        path        = $ident.Path
        startTicks  = [int64]$ident.StartTicks
        port        = $svc.Port
        launcherPid = $launcherPid
        log         = $outLog
        launchedAt  = (Get-Date).ToString('o')
    }
    Set-Record -State $State -Role $Role -Value $record
    Write-State -State $State
    Write-Ok ($svc.Label + ' 就绪（PID ' + $ident.Pid + '，已由本脚本记录托管）')
    Write-Item ('日志：' + $outLog)
    return $true
}

function Invoke-Cleanup([System.Collections.ArrayList]$Roles, $State) {
    if ($Roles.Count -eq 0) { return }
    Write-Host ''
    Write-Item '正在回滚本轮已启动的服务（仅限身份核验通过的进程）…'
    $reverseOrder = @($Roles)
    [array]::Reverse($reverseOrder)
    foreach ($role in $reverseOrder) {
        $rec = Get-Record -State $State -Role $role
        if ($null -eq $rec) { continue }
        $check = Test-OwnedRecord -Rec $rec
        if (-not $check.Match) {
            Write-Warn2 ($script:Services[$role].Label + ' 身份核验未通过（' + $check.Why + '），跳过')
            continue
        }
        try {
            Stop-Process -Id ([int]$rec.pid) -ErrorAction Stop
            [void](Wait-PortState -Port ([int]$rec.port) -ShouldListen $false -TimeoutSec 15)
            Write-Item ($script:Services[$role].Label + ' 已停止（PID ' + $rec.pid + '）')
        } catch {
            Write-Warn2 ($script:Services[$role].Label + ' 停止失败：' + $_.Exception.Message)
        }
        Remove-Record -State $State -Role $role
    }
    Write-State -State $State
}

function Invoke-Start {
    Write-Title 'LocalRAG 开发环境启动'
    Write-Item ('项目根：' + $script:Root)
    Initialize-Dirs
    Write-Item ('状态目录：' + $script:StateDir)

    $problems = Test-Prerequisites
    if ($problems.Count -gt 0) {
        Write-Err2 '运行环境检查未通过：'
        foreach ($p in $problems) { Write-Item ' - ' + $p }
        Write-Item '未启动任何服务。'
        return 1
    }
    Write-Ok '运行环境检查通过（解释器 / jar / java / npm / node_modules 均存在）'

    $ollama = Get-OllamaStatus
    if ($ollama.Running) { Write-Ok ('Ollama 可用：' + $ollama.Detail + '（本脚本不启动、不关闭、不改配置）') }
    else { Write-Warn2 ('Ollama 当前不可达（' + $ollama.Detail + '）：问答功能可能不可用，本脚本不会启动它') }

    $state = Read-State
    if ($null -eq $state.services) {
        $state | Add-Member -NotePropertyName services -NotePropertyValue ([pscustomobject]@{}) -Force
    }
    $started = New-Object System.Collections.ArrayList
    $failures = New-Object System.Collections.ArrayList

    Write-Host ''
    Write-Item '按依赖顺序启动：Python → Java → Vite'
    foreach ($role in $script:StartOrder) {
        $before = $started.Count
        $ok = Start-One -Role $role -State $state -StartedThisRun $started
        if (-not $ok) {
            [void]$failures.Add($role)
            break
        }
        if ($started.Count -gt $before) { Write-Host '' }
    }

    if ($failures.Count -gt 0) {
        Write-Host ''
        Write-Err2 ('启动失败：' + (($failures | ForEach-Object { $script:Services[$_].Label }) -join '、'))
        Invoke-Cleanup -Roles $started -State $state
        Write-Host ''
        Write-Item '本轮已回滚；启动前已在运行的服务未受影响。'
        return 1
    }

    Write-State -State $state
    Write-Host ''
    Write-Title '启动完成'
    Write-Ok 'Python AI 服务   http://127.0.0.1:8001/internal/health'
    Write-Ok 'Java 后端        http://127.0.0.1:8080/api/…'
    Write-Ok 'Vite 前端        http://127.0.0.1:5173/  ← 请在此页面检验'
    Write-Item ('日志目录：' + $script:LogDir)
    Write-Item ('状态文件：' + $script:StateFile)

    Write-Host ''
    Write-Item 'Opening browser…'
    try { Start-Process 'http://127.0.0.1:5173/' ; Write-Ok '已在默认浏览器打开前端页面' }
    catch { Write-Warn2 ('自动打开浏览器失败，请手动访问 http://127.0.0.1:5173/ ：' + $_.Exception.Message) }
    return 0
}

# =====================================================================
# 关闭
# =====================================================================
function Stop-One([string]$Role, $State) {
    $svc = $script:Services[$Role]
    $rec = Get-Record -State $State -Role $Role
    if ($null -eq $rec) {
        Write-Item ($svc.Label + '：无本脚本托管记录，跳过（不会关闭由你或其他程序启动的进程）')
        return $true
    }
    if ($rec.owned -ne $true) {
        Write-Item ($svc.Label + '：记录为非托管（启动前已存在），跳过')
        return $true
    }

    $check = Test-OwnedRecord -Rec $rec
    if (-not $check.Match) {
        Write-Warn2 ($svc.Label + '：身份核验未通过（' + $check.Why + '），按安全策略不关闭')
        Remove-Record -State $State -Role $Role
        Write-State -State $State
        return $true
    }

    $procId = [int]$rec.pid
    Write-Item ($svc.Label + '：正在停止 PID ' + $procId + '（身份已核验：' + $rec.name + '）…')
    $stopped = $false
    try {
        $proc = Get-Process -Id $procId -ErrorAction Stop
        try { [void]$proc.CloseMainWindow() } catch { }
        $deadline = (Get-Date).AddSeconds(8)
        while ((Get-Date) -lt $deadline) {
            if ($null -eq (Get-Process -Id $procId -ErrorAction SilentlyContinue)) { $stopped = $true; break }
            Start-Sleep -Milliseconds 400
        }
        if (-not $stopped) {
            Stop-Process -Id $procId -ErrorAction Stop
            $deadline = (Get-Date).AddSeconds(8)
            while ((Get-Date) -lt $deadline) {
                if ($null -eq (Get-Process -Id $procId -ErrorAction SilentlyContinue)) { $stopped = $true; break }
                Start-Sleep -Milliseconds 400
            }
            if ($stopped) { Write-Item ($svc.Label + '：已强制结束（PID ' + $procId + '）') }
        }
    } catch {
        Write-Warn2 ($svc.Label + '：停止失败：' + $_.Exception.Message)
    }

    if ($stopped) {
        [void](Wait-PortState -Port $svc.Port -ShouldListen $false -TimeoutSec 15)
        Write-Ok ($svc.Label + ' 已停止，端口 ' + $svc.Port + ' 已释放')
    } else {
        Write-Warn2 ($svc.Label + ' 仍在运行，已保留记录以便再次尝试 stop')
        return $false
    }

    # 附带清理启动器壳进程（如 npm.cmd 的 cmd.exe）：同样需要身份核验
    if ($rec.launcherPid -and ([int]$rec.launcherPid -ne $procId)) {
        $lp = Get-Process -Id ([int]$rec.launcherPid) -ErrorAction SilentlyContinue
        if ($null -ne $lp) {
            Write-Item ($svc.Label + '：清理启动器壳进程 PID ' + $rec.launcherPid + '（' + $lp.ProcessName + '）')
            try { Stop-Process -Id ([int]$rec.launcherPid) -ErrorAction Stop } catch { }
        }
    }

    Remove-Record -State $State -Role $Role
    Write-State -State $State
    return $true
}

function Invoke-Stop {
    Write-Title 'LocalRAG 开发环境关闭'
    Write-Item ('项目根：' + $script:Root)
    $state = Read-State

    if ($null -eq $state.services -or @($state.services.PSObject.Properties).Count -eq 0) {
        Write-Item '状态文件中没有任何本脚本托管的服务。'
        Write-Item '（启动前已在运行的服务、Ollama 均不在本脚本管理范围内，不会被关闭。）'
        Write-Host ''
        Write-Ok '无需关闭。'
        return 0
    }
    if ($state.root -and ($state.root -ne $script:Root)) {
        Write-Warn2 ('状态文件记录的项目根为 ' + $state.root + '，与当前 ' + $script:Root + ' 不一致')
        Write-Warn2 '为避免误杀其他项目的进程，本次不执行任何关闭操作。'
        return 1
    }

    $allOk = $true
    foreach ($role in $script:StopOrder) {
        if (-not (Stop-One -Role $role -State $state)) { $allOk = $false }
    }

    Write-Host ''
    Write-Item 'Ollama：本脚本不管理，未做任何操作。'
    if ($allOk) { Write-Ok '关闭完成。' ; return 0 }
    Write-Warn2 '部分服务未能停止，请查看上方提示。'
    return 1
}

# =====================================================================
# 状态
# =====================================================================
function Invoke-Status {
    Write-Title 'LocalRAG 开发环境状态（只读，不启动/不关闭任何服务）'
    Write-Item ('项目根：' + $script:Root)
    Write-Item ('状态目录：' + $script:StateDir)

    $state = Read-State
    Write-Host ''
    Write-Host ('  {0,-14} {1,-8} {2,-7} {3,-6} {4,-34} {5}' -f '服务', '状态', 'PID', '端口', '健康/接口', '本脚本托管') -ForegroundColor DarkCyan
    Write-Host ('  ' + ('-' * 96)) -ForegroundColor DarkCyan

    foreach ($role in @('python', 'java', 'vite')) {
        $svc = $script:Services[$role]
        $listener = Get-ListenerPid -Port $svc.Port
        if ($null -eq $listener) {
            Write-Host ('  {0,-14} {1,-8} {2,-7} {3,-6} {4,-34} {5}' -f $svc.Label, '未运行', '-', $svc.Port, '端口无监听', '-') -ForegroundColor DarkGray
            continue
        }
        $health = Get-Health -Role $role
        $healthText = $health.Detail
        if ($healthText.Length -gt 32) { $healthText = $healthText.Substring(0, 32) + '…' }
        $owned = '否（启动前已存在/其他来源）'
        $rec = Get-Record -State $state -Role $role
        if ($null -ne $rec) {
            $check = Test-OwnedRecord -Rec $rec
            if ($check.Match -and ([int]$rec.pid -eq [int]$listener)) { $owned = '是（可被 stop 关闭）' }
            elseif ($check.Match) { $owned = '是（但 PID 与监听者不一致，' + $rec.pid + '）' }
            else { $owned = '记录失效：' + $check.Why }
        }
        $stateText = switch ($health.State) { 'ok' { '运行中' } 'starting' { '初始化' } default { '异常' } }
        $color = switch ($health.State) { 'ok' { 'Green' } 'starting' { 'Yellow' } default { 'Red' } }
        Write-Host ('  {0,-14} {1,-8} {2,-7} {3,-6} {4,-34} {5}' -f $svc.Label, $stateText, $listener, $svc.Port, $healthText, $owned) -ForegroundColor $color
    }

    # Ollama：只检查
    $ollama = Get-OllamaStatus
    if ($ollama.Running) {
        Write-Host ('  {0,-14} {1,-8} {2,-7} {3,-6} {4,-34} {5}' -f 'Ollama', '运行中', '-', 11434, ('API ' + $ollama.Detail), '不适用（本脚本不打管）') -ForegroundColor Green
    } else {
        Write-Host ('  {0,-14} {1,-8} {2,-7} {3,-6} {4,-34} {5}' -f 'Ollama', '不可达', '-', 11434, 'API 连接失败', '不适用（本脚本不打管）') -ForegroundColor Yellow
    }

    Write-Host ''
    Write-Item '前端访问地址：http://127.0.0.1:5173/'
    Write-Item '说明：本脚本只关闭"状态目录中记录且身份核验通过"的进程，从不按端口结束进程。'
    return 0
}

# =====================================================================
# 入口
# =====================================================================
$exitCode = 0
try {
    switch ($Action) {
        'start' { $exitCode = Invoke-Start }
        'stop' { $exitCode = Invoke-Stop }
        default { $exitCode = Invoke-Status }
    }
} catch {
    Write-Host ''
    Write-Err2 ('脚本执行异常：' + $_.Exception.Message)
    Write-Item ('位置：' + $_.InvocationInfo.ScriptName + ':' + $_.InvocationInfo.ScriptLineNumber)
    $exitCode = 1
}
exit $exitCode
