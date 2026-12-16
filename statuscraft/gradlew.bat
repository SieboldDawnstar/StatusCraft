@echo off
setlocal
set APP_HOME=%~dp0
if exist "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" (
  java -Xmx1536m -jar "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" %*
) else (
  gradle %*
)
