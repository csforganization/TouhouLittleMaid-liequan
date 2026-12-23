@echo off
call "%~dp0fabric-port\gradlew.bat" -p "%~dp0fabric-port" %*
exit /b %errorlevel%
