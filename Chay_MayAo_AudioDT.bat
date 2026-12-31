@echo off
setlocal
if "%ANDROID_HOME%"=="" set "ANDROID_HOME=E:\Sdk"
if "%ANDROID_SDK_ROOT%"=="" set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
if "%ANDROID_USER_HOME%"=="" set "ANDROID_USER_HOME=E:\Android\.android"
if "%ANDROID_AVD_HOME%"=="" set "ANDROID_AVD_HOME=%ANDROID_USER_HOME%\avd"
set "PATH=%ANDROID_HOME%\platform-tools;%ANDROID_HOME%\emulator;%PATH%"

adb start-server
echo Dang mo may ao medium_phone...
start "" "%ANDROID_HOME%\emulator\emulator.exe" -avd medium_phone -no-metrics
echo Cho may ao khoi dong xong...
adb wait-for-device
:waitboot
for /f "delims=" %%i in ('adb -s emulator-5554 shell getprop sys.boot_completed 2^>nul') do set BOOT=%%i
if not "%BOOT%"=="1" (
  timeout /t 2 /nobreak >nul
  goto waitboot
)
set "APK_PATH=%~dp0app\build\outputs\apk\debug\AudioDT-x86_64-debug.apk"
if exist "%APK_PATH%" (
  echo Dang cai dat AudioDT Debug x86_64...
  adb -s emulator-5554 install -r -g "%APK_PATH%"
  adb -s emulator-5554 shell am start -n "com.audiodt.app/com.example.MainActivity"
  echo Da mo AudioDT tren may ao emulator-5554!
) else (
  echo May ao emulator-5554 da san sang! Chay ".\gradlew.bat assembleDebug" de build APK.
)
