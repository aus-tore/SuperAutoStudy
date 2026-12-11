@echo off
setlocal EnableExtensions
cd /d "%~dp0"
set "ROOT=%~dp0"

rem /selfcheck: used by installer self-check, starts backend only (no watchdog, no browser)
if /i "%~1"=="/selfcheck" goto direct

rem normal launch: silent watchdog -> bundled MySQL + backend + browser
if exist "%ROOT%watchdog.ps1" (
  start "" wscript.exe "%ROOT%launch.vbs"
  endlocal
  exit /b 0
)
goto direct

:direct
if not exist "%ROOT%logs" mkdir "%ROOT%logs"
if not exist "%ROOT%data" mkdir "%ROOT%data"
set "CFG=%ROOT%app\config"
set "SPRING_CONFIG_ADDITIONAL_LOCATION=file:%CFG:\=/%/"
set "SAS_CONFIG_DIR=%ROOT%data"
set "DBPORT=3306"
if exist "%ROOT%db-port.txt" set /p DBPORT=<"%ROOT%db-port.txt"
set "DBPORT=%DBPORT: =%"

rem bundled MySQL: start it only when the port is not already listening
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
