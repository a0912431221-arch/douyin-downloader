@echo off
setlocal
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0diagnose-startup.ps1"
set "diagnostic_exit=%errorlevel%"
pause
exit /b %diagnostic_exit%
