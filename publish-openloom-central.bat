@echo off
chcp 65001 >nul
setlocal enabledelayedexpansion
title openloom - Publish to Maven Central

rem Project root = this script's directory. Relocatable across machines.
set "PROJ=%~dp0"
set "PASSFILE=%USERPROFILE%\.m2\openloom-gpg-pass.txt"

echo ==================================================
echo   openloom  -^>  Maven Central
echo   Project: %PROJ%
echo ==================================================
echo.

rem ---------- locate gpg ----------
set "GPGOK="
where gpg >nul 2>nul && set "GPGOK=1"
if not defined GPGOK (
    for /f "delims=" %%g in ('where git 2^>nul') do (
        if exist "%%~dpg..\usr\bin\gpg.exe" (
            set "PATH=%%~dpg..\usr\bin;!PATH!"
            set "GPGOK=1"
        )
    )
)
if not defined GPGOK if exist "%ProgramFiles%\Git\usr\bin\gpg.exe" (
    set "PATH=%ProgramFiles%\Git\usr\bin;!PATH!"
    set "GPGOK=1"
)
if not defined GPGOK (
    echo [ERROR] gpg not found. Install Git for Windows, which bundles gpg.
    pause
    exit /b 1
)

rem ---------- locate maven ----------
set "MVNCMD="
where mvn >nul 2>nul && set "MVNCMD=mvn"
if not defined MVNCMD if exist "%PROJ%mvnw.cmd" set "MVNCMD=%PROJ%mvnw.cmd"
if not defined MVNCMD (
    for /d %%d in ("%LOCALAPPDATA%\Programs\IntelliJ IDEA*") do (
        if exist "%%~d\plugins\maven-plugin\lib\maven3\bin\mvn.cmd" set "MVNCMD=%%~d\plugins\maven-plugin\lib\maven3\bin\mvn.cmd"
    )
)
if not defined MVNCMD (
    for /d %%d in ("%ProgramFiles%\JetBrains\IntelliJ IDEA*") do (
        if exist "%%~d\plugins\maven-plugin\lib\maven3\bin\mvn.cmd" set "MVNCMD=%%~d\plugins\maven-plugin\lib\maven3\bin\mvn.cmd"
    )
)
if not defined MVNCMD (
    echo [ERROR] Maven not found. Put mvn on PATH, add a Maven wrapper, or install IntelliJ IDEA.
    pause
    exit /b 1
)

rem ---------- locate JDK with javadoc ----------
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javadoc.exe" goto :jh_done
set "JAVA_HOME="
for /d %%j in ("%USERPROFILE%\.jdks\openjdk-25*") do (
    if exist "%%~j\bin\javadoc.exe" set "JAVA_HOME=%%~j"
)
if not defined JAVA_HOME (
    for /d %%j in ("%USERPROFILE%\.jdks\*25*") do (
        if exist "%%~j\bin\javadoc.exe" set "JAVA_HOME=%%~j"
    )
)
if not defined JAVA_HOME (
    for /d %%j in ("%USERPROFILE%\.jdks\*") do (
        if exist "%%~j\bin\javadoc.exe" set "JAVA_HOME=%%~j"
    )
)
if not defined JAVA_HOME (
    for /d %%j in ("%ProgramFiles%\Java\jdk*") do (
        if exist "%%~j\bin\javadoc.exe" set "JAVA_HOME=%%~j"
    )
)
:jh_done
if defined JAVA_HOME (
    set "PATH=%JAVA_HOME%\bin;!PATH!"
) else (
    echo [WARN] No JDK with javadoc found. Set JAVA_HOME before publishing.
)

rem ---------- dry check: run with --check to print toolchain only ----------
if /i "%~1"=="--check" (
    echo [check] PROJECT   : %PROJ%
    echo [check] MVN       : !MVNCMD!
    echo [check] JAVA_HOME : !JAVA_HOME!
    for /f "delims=" %%x in ('where gpg') do echo [check] GPG       : %%x
    if exist "%PASSFILE%" (
        echo [check] PASSFILE  : %PASSFILE%  ^(exists^)
    ) else (
        echo [check] PASSFILE  : %PASSFILE%  ^(missing, will prompt on first run^)
    )
    exit /b 0
)

rem ---------- gpg passphrase ----------
if exist "%PASSFILE%" (
    set /p MAVEN_GPG_PASSPHRASE=<"%PASSFILE%"
) else (
    echo First run: a GPG passphrase is needed to sign artifacts.
    set /p MAVEN_GPG_PASSPHRASE=Enter GPG passphrase - ASCII letters and digits only: 
    if not exist "%USERPROFILE%\.m2" mkdir "%USERPROFILE%\.m2" >nul 2>nul
    <nul set /p "=!MAVEN_GPG_PASSPHRASE!" >"%PASSFILE%"
    echo Saved passphrase to %PASSFILE%
)
if "!MAVEN_GPG_PASSPHRASE!"=="" (
    echo [ERROR] Empty passphrase.
    pause
    exit /b 1
)
rem MAVEN_GPG_PASSPHRASE is inherited by mvn and consumed by maven-gpg-plugin
rem via passphraseEnvName (fed to gpg over stdin, never on the command line)

rem ---------- generate key on first run ----------
gpg --list-secret-keys --with-colons 2>nul | findstr /b "sec:" >nul
if errorlevel 1 (
    echo Generating GPG signing key...
    gpg --batch --pinentry-mode loopback --passphrase "!MAVEN_GPG_PASSPHRASE!" --quick-gen-key "open-loom <miaochen@vip.qq.com>" rsa4096 sign 0
    if errorlevel 1 (
        echo [ERROR] GPG key generation failed.
        pause
        exit /b 1
    )
)

rem ---------- push public key (idempotent) ----------
set "KEYID="
for /f "tokens=5 delims=:" %%k in ('gpg --list-secret-keys --with-colons 2^>nul ^| findstr /b "sec:"') do set "KEYID=%%k"
if defined KEYID (
    echo Publishing public key !KEYID! to keyserver...
    gpg --keyserver hkps://keyserver.ubuntu.com --send-keys !KEYID!
    if errorlevel 1 (
        echo [WARN] Key upload failed, retrying over hkp...
        gpg --keyserver hkp://keyserver.ubuntu.com:80 --send-keys !KEYID!
    )
)

rem ---------- deploy ----------
echo ==================================================
echo   Building, signing and deploying (several minutes)
echo   Do NOT close this window.
echo ==================================================
echo.
cd /d "%PROJ%"
if /i "!MVNCMD!"=="mvn" (
    call mvn -B -Dstyle.color=always clean deploy -Pcentral -DskipTests
) else (
    call "!MVNCMD!" -B -Dstyle.color=always clean deploy -Pcentral -DskipTests
)
set "RC=!errorlevel!"

echo.
if "!RC!"=="0" (
    echo [OK] Upload finished. Opening Central Portal...
    start "" "https://central.sonatype.com/publishing/deployments"
) else (
    echo [FAILED] exit code !RC!
    echo Scroll up to see the error.
)
echo.
echo Window kept open - scroll up to review build warnings.
echo Press any key to close.
pause >nul
