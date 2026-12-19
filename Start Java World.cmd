@echo off
setlocal
pushd "%~dp0java" || exit /b 1
pwsh -NoProfile -File .\run.ps1 %*
if errorlevel 1 pause
popd
