@echo off
cd /d %~dp0
call "C:\Users\Dominik\Desktop\Aplikacje\SklepUnilever_v1.0.24\gradlew.bat" --no-daemon assemblePlayRelease > build_output.log 2>&1
echo BUILD_EXIT_CODE:%ERRORLEVEL% >> build_output.log