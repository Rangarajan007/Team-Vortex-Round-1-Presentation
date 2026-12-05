@echo off
rem Prints what the app can see: Java, adb, BlueStacks, microphones, voice model. Send a screenshot of this if something does not work.
setlocal
cd /d "%~dp0"
set "J=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "J=%JAVA_HOME%\bin\java.exe"
"%J%" -Dfile.encoding=UTF-8 -cp "lib\*" com.webapp.edithai.clash.desktop.MainKt --doctor
echo.
pause
