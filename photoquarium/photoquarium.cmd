@echo off
rem photoquarium.cmd - open Photoquarium in a minimal, resizable Chrome/Edge app window (Windows).
rem usage: photoquarium [WIDTHxHEIGHT] [--fullscreen^|--kiosk]
rem   photoquarium              1280x720 window
rem   photoquarium 1600x500     custom size (e.g. a wide strip)
rem   photoquarium --kiosk      borderless fullscreen (quit with q or Alt+F4)
setlocal EnableDelayedExpansion
set "NAME=photoquarium"
set "HTML=%~dp0%NAME%.html"
if not exist "%HTML%" goto nohtml
set "SIZE=1280,720"
set "EXTRA="

:args
if "%~1"=="" goto argsdone
set "A=%~1"
if /i "!A!"=="-h" goto help
if /i "!A!"=="--help" goto help
if /i "!A!"=="--kiosk" set "EXTRA=--kiosk"
if /i "!A!"=="--fullscreen" set "EXTRA=--start-fullscreen"
echo(!A!| findstr /r /x "[0-9][0-9]*x[0-9][0-9]*" >nul && set "SIZE=!A:x=,!"
shift
goto args
:argsdone

rem Prefer Chrome, fall back to Edge (preinstalled on Windows 10/11).
set "BROWSER="
for %%B in (
  "%ProgramFiles%\Google\Chrome\Application\chrome.exe"
  "%ProgramFiles(x86)%\Google\Chrome\Application\chrome.exe"
  "%LocalAppData%\Google\Chrome\Application\chrome.exe"
  "%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe"
  "%ProgramFiles%\Microsoft\Edge\Application\msedge.exe"
) do if not defined BROWSER if exist "%%~B" set "BROWSER=%%~B"
if not defined BROWSER goto nobrowser

rem file:/// URL, forward slashes; spaces left as-is (Chrome encodes them) since a literal percent sign breaks when Stream Deck passes a "%*" argument
set "URL=file:///!HTML:\=/!"

rem Separate profile: lets the window size apply, allows sound without a click, keeps your main profile untouched.
start "" "%BROWSER%" %EXTRA% --app="!URL!" --user-data-dir="%LocalAppData%\%NAME%-browser" --window-size=%SIZE% --no-first-run --no-default-browser-check --autoplay-policy=no-user-gesture-required
exit /b 0

:help
findstr /b "rem" "%~f0" | findstr /v "Separate Prefer file:///"
exit /b 0

:nohtml
echo %NAME%: %HTML% not found 1>&2
exit /b 1

:nobrowser
echo %NAME%: neither Chrome nor Edge found. Open %NAME%.html in any WebGL2 browser instead. 1>&2
exit /b 1
