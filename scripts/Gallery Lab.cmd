@echo off
setlocal
pushd "%~dp0.." || exit /b 1
if not exist ".venv\Scripts\python.exe" (
  echo Run Start World.cmd to install dependencies first.
  pause
  popd
  exit /b 1
)
".venv\Scripts\python.exe" -m world.preview || pause
popd
