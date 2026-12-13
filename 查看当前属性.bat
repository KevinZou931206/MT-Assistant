@echo off
setlocal
chcp 65001 >nul
title MT 查看当前助战属性(只读)
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0auto_zhuzhan.ps1" -CheckOnly
set "MT_EXIT_CODE=%errorlevel%"
echo.
pause
exit /b %MT_EXIT_CODE%
