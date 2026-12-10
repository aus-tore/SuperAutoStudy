@echo off
setlocal EnableExtensions
cd /d "%~dp0"
set "ROOT=%~dp0"
taskkill /IM SuperAutoStudy.exe /F >nul 2>&1
powershell -NoProfile -Command "$r=$env:ROOT; Get-Process mysqld -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.StartsWith($r) } | Stop-Process -Force" >nul 2>&1
echo 已停止 SuperAutoStudy（本目录自带的 MySQL 也已停止；系统已安装的 MySQL 不受影响）。
endlocal
