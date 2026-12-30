@echo off
cd /d "%~dp0"
where py >nul 2>nul
if errorlevel 1 (
    python jackboxctl.py test
) else (
    py -3 jackboxctl.py test
)
echo.
pause
