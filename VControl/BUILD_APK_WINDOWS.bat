@echo off
setlocal
where gradle >nul 2>nul
if errorlevel 1 (
  echo Gradle was not found.
  echo Open this folder in Android Studio, allow Gradle sync, then choose:
  echo Build ^> Build Bundle(s) / APK(s) ^> Build APK(s)
  pause
  exit /b 1
)
gradle :app:assembleDebug
if errorlevel 1 exit /b %errorlevel%
echo.
echo APK: app\build\outputs\apk\debug\app-debug.apk
pause
