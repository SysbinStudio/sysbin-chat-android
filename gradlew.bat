@rem
@rem Gradle startup script for Windows
@rem
@if "%DEBUG%"=="" @echo off
@rem ##########################################################################
@rem
@rem  Gradle startup script for Windows
@rem
@rem ##########################################################################
@setlocal
set DIRNAME=%~dp0
if "%DIRNAME%"=="" set DIRNAME=.
set APP_BASE_NAME=%~n0
set APP_HOME=%DIRNAME%

set CLASSPATH=%APP_HOME%\gradle\wrapper\gradle-wrapper.jar

@rem Determine Java command
if defined JAVA_HOME (
    set JAVACMD=%JAVA_HOME%\bin\java.exe
) else (
    set JAVACMD=java.exe
)

if not exist "%JAVACMD%" where java.exe >nul 2>&1 && set JAVACMD=java.exe

"%JAVACMD%" -classpath "%CLASSPATH%" -Dorg.gradle.appname=%APP_BASE_NAME% org.gradle.wrapper.GradleWrapperMain %*

@endlocal
exit /b %ERRORLEVEL%
