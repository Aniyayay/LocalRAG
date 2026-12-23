@echo off
chcp 65001 >nul
setlocal
title LocalRAG - start
set "PS1=%~dp0scripts\localrag.ps1"
if not exist "%PS1%" (
  echo [FAIL] Missing script: "%PS1%"
  pause
  exit /b 1
)
where pwsh.exe >nul 2>nul
if errorlevel 1 goto usepwsh51
pwsh.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%PS1%" start
goto done
:usepwsh51
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%PS1%" start
:done
set "RC=%errorlevel%"
echo.
if not "%RC%"=="0" echo [ExitCode %RC%]
if not defined LOCALRAG_NO_PAUSE pause
exit /b %RC%
