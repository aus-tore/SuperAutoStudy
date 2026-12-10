@echo off
setlocal EnableExtensions
cd /d "%~dp0"
set "ROOT=%~dp0"
if not exist "%ROOT%logs" mkdir "%ROOT%logs"
if not exist "%ROOT%data" mkdir "%ROOT%data"
set "CFG=%ROOT%app\config"
set "SPRING_CONFIG_ADDITIONAL_LOCATION=file:%CFG:\=/%/"
set "SAS_CONFIG_DIR=%ROOT%data"
set "DBPORT=3306"
if exist "%ROOT%db-port.txt" set /p DBPORT=<"%ROOT%db-port.txt"
set "DBPORT=%DBPORT: =%"

rem 自带 MySQL：仅当端口没有监听时启动它（若本机已有 MySQL 则直接使用）
if exist "%ROOT%mysql\bin\mysqld.exe" if exist "%ROOT%mysql\my.ini" (
  powershell -NoProfile -Command "try { $c=New-Object Net.Sockets.TcpClient; $c.Connect('127.0.0.1',[int]$env:DBPORT); $c.Close(); exit 0 } catch { exit 1 }"
  if errorlevel 1 (
    start "" /b "%ROOT%mysql\bin\mysqld.exe" --defaults-file="%ROOT%mysql\my.ini"
    for /l %%i in (1,1,45) do (
      powershell -NoProfile -Command "try { $c=New-Object Net.Sockets.TcpClient; $c.Connect('127.0.0.1',[int]$env:DBPORT); $c.Close(); exit 0 } catch { exit 1 }" >nul 2>&1
      if not errorlevel 1 goto dbready
      timeout /t 1 /nobreak >nul
    )
  )
)
:dbready
start "" "%ROOT%app\SuperAutoStudy.exe"
endlocal
