@echo off
setlocal
set "app=%~dp0dist\fix-0.1.4\win-unpacked\DouyinDownloader.exe"
if not exist "%app%" (
  echo Missing version 0.1.4. Build or extract the complete application first.
  pause
  exit /b 1
)
start "" "%app%"
