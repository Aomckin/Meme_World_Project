@echo off
setlocal
pushd "%~dp0.." || exit /b 1
if not exist ".venv\Scripts\python.exe" (
  python -m venv .venv || goto failed
)
".venv\Scripts\python.exe" -c "import fastapi, uvicorn, PIL, jinja2, python_multipart" 2>nul || (
  ".venv\Scripts\python.exe" -m pip install -r config\requirements.txt || goto failed
)
".venv\Scripts\python.exe" -m world %* || goto failed
popd
exit /b 0
:failed
popd
pause
exit /b 1
