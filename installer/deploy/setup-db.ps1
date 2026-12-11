param(
    [Parameter(Mandatory = $true)][string]$AppDir,
    [string]$DbPassword = "123456",
    [string]$DbName = "tihai"
)

# 本程序始终使用安装目录内的随包 MySQL：
# 软件、运行环境、MySQL 数据（含题库）全部位于安装盘（默认 D 盘），不写入系统盘。
$ErrorActionPreference = "Continue"
$AppDir = [System.IO.Path]::GetFullPath($AppDir)
$logDir = Join-Path $AppDir "logs"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$logFile = Join-Path $logDir "install.log"

function Log([string]$msg) {
    $line = "[{0}] {1}" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"), $msg
    Add-Content -LiteralPath $logFile -Value $line -Encoding UTF8
}

function Write-Utf8([string]$path, [string]$text) {
    $dir = Split-Path -Parent $path
    if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    [System.IO.File]::WriteAllText($path, $text, (New-Object System.Text.UTF8Encoding($false)))
}

function Test-Port([string]$hostName, [int]$port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect($hostName, $port, $null, $null)
        if (-not $iar.AsyncWaitHandle.WaitOne(1000)) { return $false }
        $client.EndConnect($iar)
        return $true
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Wait-Port([string]$hostName, [int]$port, [int]$seconds) {
    for ($i = 0; $i -lt $seconds; $i++) {
        if (Test-Port $hostName $port) { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

$DbName = ($DbName -replace '[^A-Za-z0-9_]', '')
if ([string]::IsNullOrWhiteSpace($DbName)) { $DbName = "tihai" }
$safePwd = $DbPassword.Replace("'", "''")
$mysqlHome = Join-Path $AppDir "mysql"
$mysqld = Join-Path $mysqlHome "bin\mysqld.exe"
$client = Join-Path $mysqlHome "bin\mysql.exe"
$schema = Join-Path $AppDir "deploy\sql\install_schema.sql"
$dataDir = Join-Path $mysqlHome "data"
$tmpDir = Join-Path $mysqlHome "tmp"
$myIni = Join-Path $mysqlHome "my.ini"
$portFile = Join-Path $AppDir "db-port.txt"

Log "开始初始化随包 MySQL：安装目录=$AppDir 数据库=$DbName"

if (-not (Test-Path $mysqld) -or -not (Test-Path $client)) {
    Log "随包 MySQL 缺失，无法初始化"
    exit 0
}

function Invoke-MySql([string[]]$cmdArgs) {
    $out = & $client @cmdArgs 2>&1
    foreach ($line in $out) {
        if ($null -ne $line -and "$line".Trim().Length -gt 0) { Log ("mysql> " + $line) }
    }
    return $LASTEXITCODE
}

# 选择端口：优先复用上次安装的端口，否则在 3306-3310 中选一个空闲端口
$dbPort = 0
if (Test-Path $portFile) {
    $saved = (Get-Content $portFile -ErrorAction SilentlyContinue | Select-Object -First 1)
    if ($saved -match '^\d+$') { $dbPort = [int]$saved }
}
if ($dbPort -le 0) {
    for ($p = 3306; $p -le 3310; $p++) {
        if (-not (Test-Port "127.0.0.1" $p)) { $dbPort = $p; break }
    }
}
if ($dbPort -le 0) {
    Log "3306-3310 端口均被占用，无法启动随包 MySQL"
    exit 0
}
Log "随包 MySQL 使用端口：$dbPort"

New-Item -ItemType Directory -Force -Path $dataDir | Out-Null
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null

$ini = @"
[mysqld]
basedir=$($mysqlHome.Replace('\','/'))
datadir=$($dataDir.Replace('\','/'))
tmpdir=$($tmpDir.Replace('\','/'))
port=$dbPort
bind-address=127.0.0.1
character-set-server=utf8mb4
collation-server=utf8mb4_general_ci
"@
Write-Utf8 $myIni $ini

$needStart = $true
if (Test-Path (Join-Path $dataDir "mysql")) {
    if (Test-Port "127.0.0.1" $dbPort) {
        # 端口已被占用：可能是上次启动的随包 MySQL，也可能是其他程序
        $needStart = $false
        Log "端口 $dbPort 已在监听，尝试直接连接"
    }
} else {
    Log "初始化 MySQL 数据目录 $dataDir"
    $initOut = Join-Path $logDir "mysql-init.log"
    $initErr = Join-Path $logDir "mysql-init.err.log"
    $initArgs = "--defaults-file=""$myIni"" --initialize-insecure --console"
    $initProc = Start-Process -FilePath $mysqld -ArgumentList $initArgs -WindowStyle Hidden -Wait -PassThru -RedirectStandardOutput $initOut -RedirectStandardError $initErr
    Log "mysqld 初始化退出码：$($initProc.ExitCode)"
    if ($initProc.ExitCode -ne 0 -or -not (Test-Path (Join-Path $dataDir "mysql"))) {
        Log "MySQL 初始化失败，请查看 $initOut 与 $initErr"
        exit 0
    }
}

if ($needStart) {
    Log "启动随包 MySQL"
    Start-Process -FilePath $mysqld -ArgumentList "--defaults-file=$myIni" -WindowStyle Hidden
    if (-not (Wait-Port "127.0.0.1" $dbPort 90)) {
        Log "MySQL 启动超时"
        exit 0
    }
}

# 首次初始化后 root 为空密码；若已设置过密码则校验安装时填写的密码
$code = Invoke-MySql @("--user=root", "--host=localhost", "--port=$dbPort", "--skip-password", "-e", "SELECT 1;")
if ($code -eq 0) {
    Log "设置 root 密码"
    $alter = "ALTER USER 'root'@'localhost' IDENTIFIED BY '$safePwd';"
    $code = Invoke-MySql @("--user=root", "--host=localhost", "--port=$dbPort", "--skip-password", "-e", $alter)
    if ($code -ne 0) {
        Log "设置 root 密码失败"
        exit 0
    }
} else {
    $code = Invoke-MySql @("--user=root", "--password=$DbPassword", "--host=localhost", "--port=$dbPort", "-e", "SELECT 1;")
    if ($code -ne 0) {
        Log "已有数据目录的 root 密码与本次填写不一致，请改用原密码或删除 $dataDir 后重装"
        exit 0
    }
}

Log "创建数据库（如不存在）"
$createSql = "CREATE DATABASE IF NOT EXISTS ``$DbName`` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;"
$code = Invoke-MySql @("--user=root", "--password=$DbPassword", "--host=localhost", "--port=$dbPort", "-e", $createSql)
if ($code -ne 0) {
    Log "创建数据库失败"
    exit 0
}

if (Test-Path $schema) {
    Log "导入建表脚本（只创建缺失的表，不会删除已有数据）"
    $schemaFwd = $schema.Replace("\", "/")
    $code = Invoke-MySql @("--user=root", "--password=$DbPassword", "--host=localhost", "--port=$dbPort", $DbName, "-e", "source ""$schemaFwd""")
    if ($code -ne 0) {
        Log "建表脚本导入失败"
        exit 0
    }
}

Write-Utf8 $portFile "$dbPort"

# 兼容旧版安装：早期建表脚本的 th_wk_user 缺少主键列 id，会导致用户/日志查询报 Unknown column 'id'
$hasId = & $client @("--user=root", "--password=$DbPassword", "--host=localhost", "--port=$dbPort", "-N", "-B", $DbName, "-e", "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='th_wk_user' AND COLUMN_NAME='id';") 2>$null
if (("$hasId".Trim()) -eq "0") {
    Log "检测到 th_wk_user 缺少 id 列，开始补齐"
    $code = Invoke-MySql @("--user=root", "--password=$DbPassword", "--host=localhost", "--port=$dbPort", $DbName, "-e", "ALTER TABLE ``th_wk_user`` ADD COLUMN ``id`` bigint NOT NULL AUTO_INCREMENT PRIMARY KEY FIRST;")
    if ($code -eq 0) { Log "th_wk_user.id 补齐完成" } else { Log "th_wk_user.id 补齐失败，请检查日志" }
}

$cfgDir = Join-Path $AppDir "app\config"
$cfgPath = Join-Path $cfgDir "application-dev.yml"
$logPath = (Join-Path $AppDir "logs\superauto.log").Replace("\", "/")
$jdbcUrl = "jdbc:mysql://localhost:${dbPort}/${DbName}?serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"
$cfg = @"
server:
  port: 3030
spring:
  datasource:
    url: '$jdbcUrl'
    username: 'root'
    password: '$safePwd'
    driver-class-name: com.mysql.cj.jdbc.Driver
logging:
  file:
    name: '$logPath'
"@
Write-Utf8 $cfgPath $cfg
# 同时写到安装目录的 config 下：Spring Boot 默认会加载工作目录下的 config/application-dev.yml，
# 这样无论从快捷方式（start.bat 切到安装目录）还是直接运行 app 下的 exe，都能读到同一份数据库配置
$rootCfgPath = Join-Path $AppDir "config\application-dev.yml"
Write-Utf8 $rootCfgPath $cfg
Log "配置已写入：$cfgPath"
Log "配置副本已写入：$rootCfgPath"
Log "数据库初始化完成（数据目录：$dataDir）"
exit 0
