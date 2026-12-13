@echo off
setlocal
chcp 65001 >nul
title MT 场外助战自动刷属性
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0auto_zhuzhan.ps1" %*
set "MT_EXIT_CODE=%errorlevel%"
echo.
pause
exit /b %MT_EXIT_CODE%
