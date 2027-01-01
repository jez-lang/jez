@echo on
rem The workflow goes on in its own folder after this.
setlocal
rem Uses the archive as somebody does who has unpacked it.
for %%f in (target\jez-*.tar.gz) do set "version=%%~nf"
set "version=%version:.tar=%"
tar -xzf "target\%version%.tar.gz" -C "%RUNNER_TEMP%" || exit /b 1
cd /d "%RUNNER_TEMP%"
call %version%\bin\jez.cmd version || exit /b 1
call %version%\bin\jez.cmd new shop || exit /b 1
cd shop
call ..\%version%\bin\jez.cmd check || exit /b 1
call ..\%version%\bin\jez.cmd format --check || exit /b 1
call ..\%version%\bin\jez.cmd run || exit /b 1
cd ..
clang -O2 "%GITHUB_WORKSPACE%\tools\windows-repl.c" -o windows-repl.exe || exit /b 1
windows-repl.exe "%RUNNER_TEMP%\%version%\bin\jez.cmd" || exit /b 1
