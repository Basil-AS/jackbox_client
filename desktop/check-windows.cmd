@echo off
chcp 65001 >nul
cd /d "%~dp0"
if exist jackboxctl.exe (
    jackboxctl.exe test
) else (
    where py >nul 2>nul
    if errorlevel 1 (
        python jackboxctl.py test
    ) else (
        py -3 jackboxctl.py test
    )
)
echo.
pause
