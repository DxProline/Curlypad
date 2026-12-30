@echo off
REM Example for coloring: ťhě břówň hořsé 🐎
:: the second kind of a comment
chcp 65001 >nul
setlocal
set "COUNT=0"
for %%i in (1 2 3 4) do (
    if %%i GTR 2 (
        if not "%%i"=="4" (
            set "COUNT=%%i"
        )
    )
)
call :report "áwfully REM is not a comment"
goto :finish
:report
echo Šaid: %~1, count %COUNT%
exit /b 0
:finish
endlocal
