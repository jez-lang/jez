@echo on
rem Uses the archive as somebody does who has unpacked it.
tar -xzf target\jez-0.6.0.tar.gz -C "%RUNNER_TEMP%" || exit /b 1
cd /d "%RUNNER_TEMP%"
call jez-0.6.0\bin\jez.cmd version || exit /b 1
call jez-0.6.0\bin\jez.cmd new shop || exit /b 1
cd shop
call ..\jez-0.6.0\bin\jez.cmd check || exit /b 1
call ..\jez-0.6.0\bin\jez.cmd format --check || exit /b 1
call ..\jez-0.6.0\bin\jez.cmd run || exit /b 1
