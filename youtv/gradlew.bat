@echo off
setlocal
set APP_HOME=%~dp0
if "%APP_HOME%"=="" set APP_HOME=.
set "CLASSPATH=%APP_HOME%gradle\wrapper\gradle-wrapper.jar"
set JAVA_EXE=java.exe
if defined JAVA_HOME set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
"%JAVA_EXE%" -classpath "%CLASSPATH%" org.gradle.wrapper.GradleWrapperMain %*
endlocal
