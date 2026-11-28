@echo off
rem Starts Jot with no window on Windows. Stop it with: jot.bat --stop
cd /d "%~dp0"
set PY=python
set PYW=pythonw
if exist .venv\Scripts\python.exe (set PY=.venv\Scripts\python.exe& set PYW=.venv\Scripts\pythonw.exe)
if "%1"=="--stop" (%PY% jot.py --stop& goto :eof)
start "" %PYW% jot.py --quiet %*
echo Jot is listening in the background. Stop with: jot.bat --stop
