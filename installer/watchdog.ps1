param(
    [string]$AppDir
)

# SuperAutoStudy watchdog: keeps backend + bundled MySQL alive, exposes a tiny
# local control API on 127.0.0.1:3031 so the console page can restart the
# backend or shut everything down. Runs hidden (started by launch.vbs).

$ErrorActionPreference = "SilentlyContinue"
if (-not $AppDir) { $AppDir = Split-Path -Parent $PSCommandPath }
$AppDir = [System.IO.Path]::GetFullPath($AppDir)

$logDir = Join-Path $AppDir "logs"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$logFile = Join-Path $logDir "watchdog.log"
$exitFlag = Join-Path $logDir "watchdog-exit.flag"
$exePath = Join-Path $AppDir "app\SuperAutoStudy.exe"
$appConfig = (Join-Path $AppDir "app\config").Replace("\", "/")
$dataDir = Join-Path $AppDir "data"

$APP_PORT = 3030
$WD_PORT = 3031
$DB_PORT = 3306
$portFile = Join-Path $AppDir "db-port.txt"
if (Test-Path $portFile) {
    $saved = (Get-Content -LiteralPath $portFile -Raw).Trim()
    if ($saved -match '^\d+$') { $DB_PORT = [int]$saved }
}

$env:SAS_CONFIG_DIR = $dataDir
$env:SPRING_CONFIG_ADDITIONAL_LOCATION = "file:$appConfig/"

function Log([string]$msg) {
    $line = "[{0}] {1}" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"), $msg
    Add-Content -LiteralPath $logFile -Value $line -Encoding UTF8
}

function Test-Port([int]$port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect("127.0.0.1", $port, $null, $null)
        if (-not $iar.AsyncWaitHandle.WaitOne(800)) { return $false }
        $client.EndConnect($iar)
        return $true
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Wait-Port([int]$port, [int]$seconds) {
    for ($i = 0; $i -lt $seconds; $i++) {
        if (Test-Port $port) { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

function Start-Db {
    if (Test-Port $DB_PORT) { return }
    $mysqld = Join-Path $AppDir "mysql\bin\mysqld.exe"
    $ini = Join-Path $AppDir "mysql\my.ini"
    if ((Test-Path $mysqld) -and (Test-Path $ini)) {
        Log "starting bundled MySQL on port $DB_PORT"
        Start-Process -FilePath $mysqld -ArgumentList "--defaults-file=$ini" -WorkingDirectory $AppDir -WindowStyle Hidden
        [void](Wait-Port $DB_PORT 60)
    }
}

function Stop-App {
    Get-Process SuperAutoStudy -ErrorAction SilentlyContinue | ForEach-Object {
        try { Stop-Process -Id $_.Id -Force } catch { }
    }
}

function Start-App {
    if (-not (Test-Path $exePath)) {
        Log "app exe not found: $exePath"
        return
    }
    Log "starting backend"
    Start-Process -FilePath $exePath -WorkingDirectory $AppDir -WindowStyle Hidden
}

function Stop-BundledMysql {
    Get-Process mysqld -ErrorAction SilentlyContinue | ForEach-Object {
        try {
            if ($_.Path -and $_.Path.StartsWith($AppDir)) { Stop-Process -Id $_.Id -Force }
        } catch { }
    }
}

# 已有守护进程在运行时直接退出，避免重复拉起
if (Test-Port $WD_PORT) {
    Log "another watchdog is already running, exit"
    exit 0
}

if (Test-Path $exitFlag) { Remove-Item -LiteralPath $exitFlag -Force }
Log "watchdog started, app dir: $AppDir"

$listener = New-Object System.Net.HttpListener
$listener.Prefixes.Add("http://127.0.0.1:$WD_PORT/")
try {
    $listener.Start()
} catch {
    Log ("cannot listen on $WD_PORT : " + $_.Exception.Message)
    exit 0
}

$browserOpened = $false
$pending = $listener.BeginGetContext($null, $null)

while ($true) {
    if (Test-Path $exitFlag) {
        Log "exit flag found, stop all"
        Stop-App
        Stop-BundledMysql
        Remove-Item -LiteralPath $exitFlag -Force
        break
    }

    if ($pending.AsyncWaitHandle.WaitOne(4000)) {
        try {
            $ctx = $listener.EndGetContext($pending)
            $path = $ctx.Request.Url.AbsolutePath.ToLower()
            $body = "ok"
            $action = "none"
            switch ($path) {
                "/ping" { $body = "alive"; $action = "ping" }
                "/status" { $body = '{"app":' + (Test-Port $APP_PORT).ToString().ToLower() + ',"watchdog":true}'; $action = "status" }
                "/restart" {
                    Log "restart requested from console"
                    Stop-App
                    Start-Sleep -Seconds 2
                    Start-Db
                    Start-App
                    $body = "restarting"
                    $action = "restart"
                }
                "/exit" {
                    Log "exit requested from console"
                    Stop-App
                    Stop-BundledMysql
                    $body = "bye"
                    $action = "exit"
                }
                default { $body = "unknown"; $action = "unknown" }
            }
            $buffer = [System.Text.Encoding]::UTF8.GetBytes($body)
            $ctx.Response.StatusCode = 200
            $ctx.Response.ContentType = "text/plain; charset=utf-8"
            $ctx.Response.Headers.Add("Access-Control-Allow-Origin", "*")
            $ctx.Response.Headers.Add("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            $ctx.Response.Headers.Add("Access-Control-Allow-Headers", "*")
            $ctx.Response.OutputStream.Write($buffer, 0, $buffer.Length)
            $ctx.Response.OutputStream.Close()
            if ($action -eq "exit") {
                break
            }
        } catch {
            Log ("request error: " + $_.Exception.Message)
        }
        $pending = $listener.BeginGetContext($null, $null)
    }

    # 保活：数据库 / 后端掉线就拉起
    if (-not (Test-Port $DB_PORT)) { Start-Db }
    if (-not (Test-Port $APP_PORT)) {
        Log "backend is down, restarting"
        Start-App
        [void](Wait-Port $APP_PORT 90)
    }
    if (-not $browserOpened -and (Test-Port $APP_PORT)) {
        $browserOpened = $true
        Log "opening console page"
        Start-Process "http://localhost:$APP_PORT"
    }
}

try { $listener.Stop(); $listener.Close() } catch { }
Log "watchdog stopped"
