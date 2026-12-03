@echo off
REM user-service :8082
REM Requires MySQL on 127.0.0.1:3307 with schema health_user (see user-service/.../db/mysql/schema.sql).

cd /d "%~dp0.."
title user-service :8082

call "%~dp0env.bat"
if errorlevel 1 (
  echo [ERROR] Java not found. Install JDK 21 or add java.exe to PATH.
  exit /b 1
)

REM 发信配置：_launch\mail.txt 里是 KEY=VALUE，缺文件就退回控制台模式（验证码打在窗口里）
if exist "%~dp0mail.txt" (
  for /f "usebackq eol=# tokens=1* delims==" %%A in ("%~dp0mail.txt") do set "%%A=%%B"
) else (
  echo [INFO] No _launch\mail.txt - verification codes will be printed here instead of mailed.
  echo        Copy _launch\mail.txt.example to mail.txt to send real mail through QQ SMTP.
  echo.
)

echo Starting user-service on 8082 ...
echo.

"%JAVA_CMD%" -jar user-service\target\user-service-0.1.0-SNAPSHOT.jar --server.port=8082

echo.
echo user-service exited with code %errorlevel%.
