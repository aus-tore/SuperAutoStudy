param(
    [Parameter(Mandatory = $true)][string]$AppDir
)

$ErrorActionPreference = "Continue"
$AppDir = [System.IO.Path]::GetFullPath($AppDir)
$logDir = Join-Path $AppDir "logs"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$logFile = Join-Path $logDir "install.log"
$resultFile = Join-Path $logDir "selfcheck.txt"

function Log([string]$msg) {
    $line = "[{0}] {1}" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"), $msg
    Add-Content -LiteralPath $logFile -Value $line -Encoding UTF8
}

function Write-Result([string]$text) {
    [System.IO.File]::WriteAllText($resultFile, $text, (New-Object System.Text.UTF8Encoding($false)))
}

Log "开始安装后自检"
$startBat = Join-Path $AppDir "start.bat"
if (-not (Test-Path $startBat)) {
    Write-Result "自检失败：未找到 start.bat"
    Log "自检失败：start.bat 缺失"
exit 0
}

# 3030 若已被其他程序占用（例如本机还跑着旧实例），自检结果会失真，这里直接给出提示
$portBusy = $false
try {
    $probe = New-Object System.Net.Sockets.TcpClient
    $iar = $probe.BeginConnect("127.0.0.1", 3030, $null, $null)
    if ($iar.AsyncWaitHandle.WaitOne(800)) { $probe.EndConnect($iar); $portBusy = $true }
    $probe.Close()
} catch { $portBusy = $false }
if ($portBusy) {
    Write-Result ("自检跳过：3030 端口已被其他程序占用。" + "`r`n" + "请先关闭占用 3030 的程序（例如旧版本实例），再双击 start.bat 启动。")
    Log "3030 已被占用，跳过自检"
    exit 0
}

Start-Process -FilePath $startBat -ArgumentList "/selfcheck" -WorkingDirectory $AppDir -WindowStyle Hidden

$health = $null
$ok = $false
for ($i = 0; $i -lt 90; $i++) {
    try {
        $health = Invoke-RestMethod -Uri "http://localhost:3030/chaoxing/dashboard/health" -TimeoutSec 2
        if ($health -and "$($health.code)" -eq "200") { $ok = $true; break }
    } catch { }
    Start-Sleep -Seconds 1
}

$envData = $null
$envOk = $false
$consoleOk = $false
$docsOk = $false
if ($ok) {
    try {
        $resp = Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:3030/chaoxing/dashboard/env" -TimeoutSec 10
        $envData = [System.Text.Encoding]::UTF8.GetString($resp.RawContentStream.ToArray()) | ConvertFrom-Json
        $envOk = [bool]($envData.data.allPass)
    } catch {
        Log ("环境自检请求失败：" + $_.Exception.Message)
    }
    try {
        $resp = Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:3030/" -TimeoutSec 10
        $consoleOk = ($resp.StatusCode -eq 200)
    } catch { }
    try {
        $resp = Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:3030/docs/README.md" -TimeoutSec 10
        $docsOk = ($resp.StatusCode -eq 200)
    } catch { }
}

$cfgFile = Join-Path $AppDir "app\config\application-dev.yml"
$portFile = Join-Path $AppDir "db-port.txt"
$configOk = (Test-Path $cfgFile)
$portOk = $false
$dbPort = ""
if (Test-Path $portFile) {
    $dbPort = (Get-Content $portFile -ErrorAction SilentlyContinue | Select-Object -First 1)
    if ($dbPort) { $dbPort = $dbPort.Trim() }
    if ($envData -and $dbPort -and "$($envData.data.dbUrl)".Contains(":$dbPort/")) { $portOk = $true }
}

$lines = New-Object System.Collections.Generic.List[string]
$lines.Add("SuperAutoStudy 安装自检报告")
$lines.Add("时间：" + (Get-Date -Format "yyyy-MM-dd HH:mm:ss"))
$lines.Add("安装目录：" + $AppDir)
$lines.Add("服务健康检查：" + $(if ($ok) { "通过" } else { "失败" }))
$lines.Add("控制台页面：" + $(if ($consoleOk) { "可访问" } else { "不可访问" }))
$lines.Add("内置文档：" + $(if ($docsOk) { "可访问" } else { "不可访问" }))
$lines.Add("数据库配置：" + $(if ($configOk) { "已生成" } else { "缺失" }))
$lines.Add("数据库端口：" + $(if ($portOk) { "与运行实例一致（" + $dbPort + "）" } else { "不一致或缺失" }))
if ($envData) {
    $d = $envData.data
    $lines.Add("Java：" + $d.javaVersion)
    $lines.Add("MySQL：" + $d.mysqlVersion)
    $lines.Add("数据库连接地址：" + $d.dbUrl)
    $lines.Add("环境检查：" + $(if ($envOk) { "全部通过" } else { "存在不满足项" }))
    foreach ($c in $d.checks) {
        $lines.Add(("  - {0}：{1}（要求 {2}，实际 {3}）" -f $c.name, $(if ($c.pass) { "通过" } else { "异常" }), $c.required, $c.actual))
    }
} else {
    $lines.Add("环境检查：未获取到结果")
}
$lines.Add("AI 配置：安装包不包含任何 Key，请启动后在控制台 AI 接入中填写")
$allOk = $ok -and $envOk -and $consoleOk -and $docsOk -and $configOk -and $portOk
$lines.Add("结论：" + $(if ($allOk) { "自检通过" } else { "自检未通过，请把本文件反馈给开发者" }))
Write-Result ($lines -join "`r`n")
Log ("自检结果：health={0} env={1} console={2} docs={3}" -f $ok, $envOk, $consoleOk, $docsOk)

# 关闭自检启动的进程，交给用户手动启动
try { Get-Process SuperAutoStudy -ErrorAction SilentlyContinue | Stop-Process -Force } catch { }
try {
    Get-Process mysqld -ErrorAction SilentlyContinue | ForEach-Object {
        try {
            if ($_.Path -and $_.Path.StartsWith($AppDir)) { Stop-Process -Id $_.Id -Force }
        } catch { }
    }
} catch { }
if ($dbPort) {
    try {
        Get-NetTCPConnection -LocalPort ([int]$dbPort) -State Listen -ErrorAction SilentlyContinue |
            Select-Object -ExpandProperty OwningProcess -Unique | ForEach-Object {
                $proc = Get-Process -Id $_ -ErrorAction SilentlyContinue
                if ($proc -and $proc.Path -and $proc.Path.StartsWith($AppDir)) { Stop-Process -Id $proc.Id -Force }
            }
    } catch { }
}

if ($allOk) {
    # 自检通过：清理安装用的脚本与建表脚本（应用与数据库保留）
    $deploy = Join-Path $AppDir "deploy"
    if (Test-Path $deploy) {
        Log "自检通过，清理安装临时目录：$deploy"
        Start-Process -FilePath "$env:WINDIR\System32\cmd.exe" -ArgumentList "/c", ("timeout /t 3 >nul & rmdir /s /q """ + $deploy + """") -WindowStyle Hidden
    }
    exit 0
}
exit 0