@echo off
SETLOCAL ENABLEEXTENSIONS ENABLEDELAYEDEXPANSION

rem The Java version to install when it's not installed on the system yet
if "%JBANG_DEFAULT_JAVA_VERSION%"=="" (set javaVersion=17) else (set javaVersion=%JBANG_DEFAULT_JAVA_VERSION%)

if "%JBANG_DIR%"=="" (set JBDIR=%userprofile%\.jbang) else (set JBDIR=%JBANG_DIR%)
if "%JBANG_CACHE_DIR%"=="" (set TDIR=%JBDIR%\cache) else (set TDIR=%JBANG_CACHE_DIR%)
if defined JBANG_CACHE_DIR_JDKS (set "JDKS_DIR=!JBANG_CACHE_DIR_JDKS!") else (set "JDKS_DIR=!TDIR!\jdks")
if "%JBANG_USE_NATIVE%"=="" (set JBANG_USE_NATIVE=false)

rem the native binary is always x64: GraalVM can't build for Windows ARM64,
rem and ARM64 Windows runs the x64 binary under emulation
set "jbang_arch=x64"

rem apply a staged native binary update; move keeps .new if the exe is still
rem locked (e.g. another jbang running) so it is retried on the next run
if exist "%~dp0jbang.bin-windows-%jbang_arch%.exe.new" (
  move /y "%~dp0jbang.bin-windows-%jbang_arch%.exe.new" "%~dp0jbang.bin-windows-%jbang_arch%.exe" > nul 2>&1
)

rem resolve native binary or jar path from script location
set binaryPath=
set jarPath=
if "%JBANG_USE_NATIVE%"=="true" (
  rem Look for platform-specific native binary first, then fall back to jbang.bin.exe
  if exist "%~dp0jbang.bin-windows-%jbang_arch%.exe" (
    set binaryPath=%~dp0jbang.bin-windows-%jbang_arch%.exe
  ) else if exist "%~dp0jbang.bin.exe" (
    set binaryPath=%~dp0jbang.bin.exe
  )
)
if "!binaryPath!"=="" (
  rem Fall back to JAR if no native binary found or native binary disabled
  if exist "%~dp0jbang.jar" (
    set jarPath=%~dp0jbang.jar
  ) else if exist "%~dp0.jbang\jbang.jar" (
    set jarPath=%~dp0.jbang\jbang.jar
  )
  if "%JBANG_USE_NATIVE%"=="true" if not "!jarPath!"=="" (
    echo WARNING: JBang native binary (jbang.bin-windows-%jbang_arch%.exe or jbang.bin.exe^) not found in %~dp0 1>&2
  )
)
if "!binaryPath!"=="" if "!jarPath!"=="" (
  if not exist "%JBDIR%\bin\jbang.jar" (
    set _JBANG_NATIVE_WARNED=1
    powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -Command "%~dp0jbang.ps1 version" > nul
    if !ERRORLEVEL! NEQ 0 ( exit /b !ERRORLEVEL! )
    set _JBANG_NATIVE_WARNED=
  )
  call "%JBDIR%\bin\jbang.cmd" %*
  exit /b %ERRORLEVEL%
)

if not "!binaryPath!"=="" goto :run_with_cli
if not exist "%jarPath%" goto :run_with_cli

if exist "%jarPath%.new" (
  rem a new jbang version was found, we replace the old one with it; move
  rem keeps .new if the jar is still locked so it is retried on the next run
  move /y "%jarPath%.new" "%jarPath%" > nul 2>&1
)

rem Find/get a JDK (only needed for JAR execution)
set JAVA_EXEC=
if not "%JAVA_HOME%"=="" (
  rem Determine if a (working) JDK is available in JAVA_HOME
  if exist "%JAVA_HOME%\bin\javac.exe" (
    set JAVA_EXEC=%JAVA_HOME%\bin\java.exe
  ) else (
    echo JAVA_HOME is set but does not seem to point to a valid Java JDK 1>&2
  )
)
if "!JAVA_EXEC!"=="" (
  rem Determine if a (working) JDK is available on the PATH
  where javac > nul 2>&1
  if !errorlevel! equ 0 (
    set JAVA_HOME=
    set JAVA_EXEC=java.exe
  ) else if exist "%JBDIR%\currentjdk\bin\javac.exe" (
    set JAVA_HOME=%JBDIR%\currentjdk
    set JAVA_EXEC=%JBDIR%\currentjdk\bin\java
  ) else (
    set "JAVA_HOME=!JDKS_DIR!\%javaVersion%"
    set JAVA_EXEC=!JAVA_HOME!\bin\java.exe
    rem Check if we installed a JDK before
    if not exist "!JAVA_HOME!" (
      rem If not, download and install it
      set _JBANG_NATIVE_WARNED=1
      rem PowerShell bootstraps the JDK and attempts to set the default once.
      powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -File "%~dp0jbang.ps1" version > nul
      if !ERRORLEVEL! NEQ 0 ( exit /b !ERRORLEVEL! )
      set _JBANG_NATIVE_WARNED=
    )
    rem PowerShell may have found a default JDK instead of installing the requested one.
    if not exist "!JAVA_EXEC!" if exist "!JBDIR!\currentjdk\bin\javac.exe" (
      set "JAVA_HOME=!JBDIR!\currentjdk"
      set "JAVA_EXEC=!JAVA_HOME!\bin\java.exe"
    )
    if not exist "!JAVA_EXEC!" (
      echo Missing Java executable: "!JAVA_EXEC!" 1>&2
      exit /b 1
    )
  )
)

rem Setup environment for execution
set JBANG_RUNTIME_SHELL=cmd
set JBANG_LAUNCH_CMD=%~f0
rem tell jbang whether stdin is a tty or not
2>nul >nul timeout /t 0 && (set JBANG_STDIN_NOTTY=false) || (set JBANG_STDIN_NOTTY=true)

rem execute jbang and redirect output to temporary file
rem (WARNING running jbang in parallel in quick succession will cause temp name collisions!!)
if not exist "%TDIR%" ( mkdir "%TDIR%" )
set tmpfile=%TDIR%\%RANDOM%.jbang.tmp

set CMD=!JAVA_EXEC!
SETLOCAL DISABLEDELAYEDEXPANSION
"%CMD%" > "%tmpfile%" %JBANG_JAVA_OPTIONS% -jar "%jarPath%" %* || goto :handleError
set ERROR=%ERRORLEVEL%
goto :onwards

:run_with_cli
rem Setup environment for execution
set JBANG_RUNTIME_SHELL=cmd
set JBANG_LAUNCH_CMD=%~f0
rem tell jbang whether stdin is a tty or not
2>nul >nul timeout /t 0 && (set JBANG_STDIN_NOTTY=false) || (set JBANG_STDIN_NOTTY=true)

rem execute jbang and redirect output to temporary file
if not exist "%TDIR%" ( mkdir "%TDIR%" )
set tmpfile=%TDIR%\%RANDOM%.jbang.tmp

SETLOCAL DISABLEDELAYEDEXPANSION
"%binaryPath%" > "%tmpfile%" %* || goto :handleError
set ERROR=%ERRORLEVEL%
goto :onwards

:handleError
set ERROR=%ERRORLEVEL%
rem if exit code is 0 but we got here in the error handling, there is something wrong
rem this can happen, for example, when the redirect to the temp file fails
if %ERROR% EQU 0 exit /b 1
:onwards

rem catch errorlevel straight after; rem or FOR /F swallow would have swallowed the errorlevel

if %ERROR% EQU 255 (
  rem read generated java command by jang, delete temporary file and execute.
  for %%A in ("%tmpfile%") do for /f "usebackq delims=" %%B in (%%A) do (
    set "OUTPUT=%%B"
    goto :break
  )
:break
  del /f /q "%tmpfile%"
  %OUTPUT%
  exit /b %ERRORLEVEL%
) else (
  type "%tmpfile%"
  del /f /q "%tmpfile%"
  exit /b %ERROR%
)
