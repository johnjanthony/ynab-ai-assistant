@echo off
set SERVICE_EXE=.\HTTP-Server\winsw\ynab-ai-server.exe

echo ========================================
echo YNAB AI: REBUILD & RESTART SERVICE
echo ========================================

echo [1/3] Stopping Windows Service...
%SERVICE_EXE% stop

echo [2/3] Rebuilding Maven project...
cd HTTP-Server
call mvn clean package -DskipTests
cd ..

echo [3/3] Starting Windows Service...
%SERVICE_EXE% start

echo ========================================
echo SUCCESS: YNAB AI is back online.
echo ========================================
pause
