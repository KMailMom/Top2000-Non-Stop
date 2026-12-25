@echo off
setlocal
title Top 2000 Non-Stop bouwen
cd /d "%~dp0"
set "VERSIE="
for /f "tokens=2 delims==" %%V in ('findstr /b /c:"APP_VERSION" app\config.py') do set "VERSIE=%%~V"
set "VERSIE=%VERSIE: =%"
set "VERSIE=%VERSIE:"=%"
echo.
echo ===== Top 2000 Non-Stop v%VERSIE% bouwen =====
echo Sluit eerst een draaiende Top2000-Non-Stop.exe. Dit duurt enkele minuten.
echo.

if not defined JAVA_HOME if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"

echo [1/2] Android-app testen en bouwen...
call android-app\gradlew.bat -p android-app testDebugUnitTest assembleRelease --offline
if errorlevel 1 goto fout_android
copy /y "android-app\app\build\outputs\apk\release\app-release.apk" "Top2000-Non-Stop-v%VERSIE%.apk" >nul
if errorlevel 1 goto fout_android
copy /y "Top2000-Non-Stop-v%VERSIE%.apk" "Top2000-Non-Stop.apk" >nul
set "ANDROID=gelukt: Top2000-Non-Stop-v%VERSIE%.apk"
goto windows

:fout_android
set "ANDROID=MISLUKT, zie de melding hierboven"

:windows
echo.
echo [2/2] Windows-programma testen en bouwen...
".venv\Scripts\python.exe" -m unittest discover -s tests
if errorlevel 1 goto fout_windows
".venv\Scripts\python.exe" -m PyInstaller --noconfirm --onefile --name "Top2000-Non-Stop" --icon "%CD%\app\static\app_icon.ico" --distpath dist_exe --workpath build_exe --specpath build_exe --add-data "%CD%\app\static;app\static" --add-data "%CD%\app\data;app\data" --add-data "%CD%\jingles;jingles" --collect-all av --collect-data certifi --hidden-import uvicorn.logging --hidden-import uvicorn.loops.auto --hidden-import uvicorn.protocols.http.auto --hidden-import uvicorn.protocols.websockets.auto --hidden-import uvicorn.lifespan.on --exclude-module scipy --exclude-module PIL --exclude-module tkinter --exclude-module matplotlib launcher.py
if errorlevel 1 goto fout_windows
copy /y "dist_exe\Top2000-Non-Stop.exe" "Top2000-Non-Stop.exe" >nul
if errorlevel 1 goto fout_windows
set "WINDOWS=gelukt: Top2000-Non-Stop.exe"
goto klaar

:fout_windows
set "WINDOWS=MISLUKT, zie de melding hierboven"

:klaar
echo.
echo ===== Resultaat =====
echo Android : %ANDROID%
echo Windows : %WINDOWS%
echo.
pause
