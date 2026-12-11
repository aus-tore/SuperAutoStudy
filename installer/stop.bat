@echo off
setlocal EnableExtensions
cd /d "%~dp0"
set "ROOT=%~dp0"
if not exist "%ROOT%logs" mkdir "%ROOT%logs"
rem ask the watchdog to stop and not restart anything
echo stop> "%ROOT%logs\watchdog-exit.flag"
powershell -NoProfile -Command "Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -and ($_.CommandLine -like '*watchdog.ps1*' -or $_.CommandLine -like '*launch.vbs*') } | ForEach-Object { try { Stop-Process -Id $_.ProcessId -Force } catch {} }" >nul 2>&1
taskkill /IM SuperAutoStudy.exe /F >nul 2>&1
powershell -NoProfile -Command "$r=$env:ROOT; Get-Process mysqld -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.StartsWith($r) } | Stop-Process -Force" >nul 2>&1
echo SuperAutoStudy stopped (bundled MySQL stopped; system MySQL untouched).
endlocal
