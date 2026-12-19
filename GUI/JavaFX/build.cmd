@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0build_launcher.ps1" %*
set "buildExitCode=%ERRORLEVEL%"
echo Build finished with exit code %buildExitCode%.
pause
exit /b %buildExitCode%
