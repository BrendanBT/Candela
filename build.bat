@echo off
rem Builds Candela and opens the folder that holds the finished mod.
cd /d "%~dp0"
call gradlew.bat build
if errorlevel 1 (
  echo.
  echo The build failed. Candela needs Java 25: install a JDK 25, then run this file again.
  pause
  exit /b 1
)
echo.
echo Done. The mod is in the "builds" folder next to this file.
echo Copy the candela .jar file from there into your Minecraft "mods" folder.
start "" "%~dp0builds"
pause
