@echo off
rem Starts the jez compiler on Windows. The library is in the folder next to this file's.
setlocal
set "library=%~dp0..\lib"
set "archive=%JEZ_CACHE%"
if not defined archive set "archive=%LOCALAPPDATA%\jez"
if not exist "%archive%" mkdir "%archive%" 2> nul

rem Some packages of jez have a small Java inside.
set "java=java"
if exist "%~dp0..\java\bin\java.exe" (set "java=%~dp0..\java\bin\java.exe") else if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "java=%JAVA_HOME%\bin\java.exe"
if "%java%" == "java" (
  where /q java || (
    echo jez needs Java 17 or newer 1>&2
    exit /b 1
  )
)

rem The language server runs for hours, so for it Java makes faster code. The compiler is done before that would help.
set "level=1"
if "%~1" == "lsp" set "level=4"

rem Java keeps what it has loaded in 'jez.jsa', so that the next start is faster. Older ones can't do that.
"%java%" -XX:+IgnoreUnrecognizedVMOptions -XX:+AutoCreateSharedArchive "-XX:SharedArchiveFile=%archive%\jez.jsa" ^
  -Xlog:disable -XX:TieredStopAtLevel=%level% -XX:+UseSerialGC -cp "%library%\*" jez.Main %*
exit /b %ERRORLEVEL%
