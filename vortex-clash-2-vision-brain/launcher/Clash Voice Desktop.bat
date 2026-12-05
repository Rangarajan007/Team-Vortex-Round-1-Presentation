@echo off
rem Starts Clash Voice Controller for BlueStacks without a console window.
setlocal
cd /d "%~dp0"
set "JW=javaw"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javaw.exe" set "JW=%JAVA_HOME%\bin\javaw.exe"
where "%JW%" >nul 2>nul
if errorlevel 1 if not exist "%JW%" (
  echo Java 17 or newer was not found.
  echo Install it from https://adoptium.net  ^(pick "JDK 17", Windows x64 .msi^), then run this again.
  pause
  exit /b 1
)
start "" "%JW%" -Dfile.encoding=UTF-8 -cp "lib\*" com.webapp.edithai.clash.desktop.MainKt
