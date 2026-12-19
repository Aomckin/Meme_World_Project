@echo off
setlocal
pushd "%~dp0" || exit /b 1
pwsh -NoProfile -File .\run.ps1 -Study
if errorlevel 1 pause
popd
