@echo off
title NPO Radio 2 Reclame-Vervanger
cd /d "%~dp0"
echo ==================================================
echo   NPO Radio 2 Reclame-Vervanger wordt gestart...
echo ==================================================
echo.
powershell -NoProfile -Command "Get-NetTCPConnection -LocalPort 8000 -State Listen -ErrorAction SilentlyContinue | ForEach-Object { Stop-Process -Id $_.OwningProcess -Force -ErrorAction SilentlyContinue }"
echo Open in je browser: http://127.0.0.1:8000
echo Laat dit zwarte venster open staan zolang je luistert.
echo.
start "" cmd /c "timeout /t 2 /nobreak >nul & start http://127.0.0.1:8000"
".venv\Scripts\python.exe" -m uvicorn app.main:app --host 0.0.0.0 --port 8000
echo.
echo De server is gestopt. Druk op een toets om te sluiten.
pause
