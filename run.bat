@echo off
REM Builds and starts the app on Windows. Needs Java 17 or newer (javac on PATH). No Maven needed.
setlocal
cd /d "%~dp0"
if exist build\classes rmdir /s /q build\classes
mkdir build\classes
dir /s /b src\main\java\*.java > build\sources.txt
javac --release 17 -encoding UTF-8 -d build\classes @build\sources.txt
if errorlevel 1 (
  echo Compile failed.
  exit /b 2
)
xcopy /e /q /y src\main\resources build\classes\ > nul
java -cp build\classes com.cpdra.Main %*
exit /b %errorlevel%
