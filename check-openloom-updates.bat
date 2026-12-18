@echo off
chcp 65001 >nul
setlocal EnableExtensions EnableDelayedExpansion
title openloom - 检查依赖更新

rem switch to project root (script directory)
cd /d "%~dp0"

where mvn >nul 2>nul
if errorlevel 1 (
    echo [错误] 未找到 mvn 命令，请先安装 Maven 并把 bin 目录加入 PATH。
    echo.
    pause
    exit /b 1
)

rem generate Versions plugin rule file: ignore pre-release versions (alpha/beta/rc/cr/M1/milestone/preview/ea/dev/snapshot)
set "RULESET=%TEMP%\openloom-versions-ruleset-%RANDOM%.xml"
> "%RULESET%" echo ^<?xml version="1.0" encoding="UTF-8"?^>
>> "%RULESET%" echo ^<ruleset comparisonMethod="maven"^>
>> "%RULESET%" echo   ^<rules^>
>> "%RULESET%" echo     ^<rule groupId="*" artifactId="*"^>
>> "%RULESET%" echo       ^<ignoreVersions^>
>> "%RULESET%" echo         ^<ignoreVersion type="regex"^>(?i).*[-.](alpha^|beta^|rc^|cr^|m\d+^|milestone^|preview^|ea^|dev^|incubating^|experimental^|snapshot).*^</ignoreVersion^>
>> "%RULESET%" echo         ^<ignoreVersion type="regex"^>\d{8}\.\d{6}$^</ignoreVersion^>
>> "%RULESET%" echo       ^</ignoreVersions^>
>> "%RULESET%" echo     ^</rule^>
>> "%RULESET%" echo   ^</rules^>
>> "%RULESET%" echo ^</ruleset^>

set "RULES_URL=file:///%RULESET:\=/%"
set "RULES_URL=!RULES_URL: =%%20!"

set "OUT_DEP=%TEMP%\openloom-dep-updates-%RANDOM%.log"
set "OUT_PROP=%TEMP%\openloom-prop-updates-%RANDOM%.log"

echo ==============================================================
echo   openloom 依赖更新检查（仅正式版本，已过滤 RC/Beta/SNAPSHOT 等）
echo   正在联网查询仓库，首次运行需下载插件，请耐心等待...
echo ==============================================================
echo.

echo [1/2] 检查模块实际声明的依赖更新...
rem processDependencyManagement=false etc. exclude the dependencyManagement and plugin deps
rem inherited from solon-parent; only dependencies declared by project modules are checked
call mvn -B org.codehaus.mojo:versions-maven-plugin:2.16.2:display-dependency-updates -DprocessAllModules=true -DallowSnapshots=false -DprocessDependencyManagement=false -DprocessPluginDependencies=false -DprocessPluginDependenciesInPluginManagement=false "-Dmaven.version.rules=!RULES_URL!" > "!OUT_DEP!" 2>&1
set "RC1=!errorlevel!"

echo [2/2] 检查根 pom 中定义的版本属性更新...
call mvn -B org.codehaus.mojo:versions-maven-plugin:2.16.2:display-property-updates -DprocessAllModules=true -DallowSnapshots=false "-Dmaven.version.rules=!RULES_URL!" > "!OUT_PROP!" 2>&1
set "RC2=!errorlevel!"

del "%RULESET%" >nul 2>nul

echo.
echo ==============================================================
echo   一、有更新的依赖（本项目模块实际声明的依赖，已去重）
echo ==============================================================
if not "!RC1!"=="0" goto :dep_fail
powershell -NoProfile -Command "$lines = Get-Content -LiteralPath $env:OUT_DEP -Encoding UTF8; $rows = @(); for ($i = 0; $i -lt $lines.Count; $i++) { $cur = $lines[$i]; if ($cur -match ' -> ' -and $cur -notmatch '\$\{') { if ($cur -match '^\[INFO\]\s+\S+ -> ' -and $i -gt 0 -and $lines[$i - 1] -match '\.{3,}\s*$') { $cur = $lines[$i - 1] + ' ' + $cur }; $rows += (($cur -replace '\[INFO\]\s*', ' ' -replace '\s*\.{2,}\s*', '  ').Trim()) } }; $rows = $rows | Sort-Object -Unique; if ($rows) { $rows } else { '(none)' }"
goto :dep_done
:dep_fail
echo   [错误] 依赖检查执行失败（退出码 !RC1!），ERROR 摘要：
powershell -NoProfile -Command "Get-Content -LiteralPath $env:OUT_DEP -Encoding UTF8 | Where-Object { $_ -match '^\[ERROR\]' } | Select-Object -First 20"
echo   完整日志：!OUT_DEP!
:dep_done

echo.
echo ==============================================================
echo   二、根 pom 中有新版本的版本属性（已去重）
echo ==============================================================
if not "!RC2!"=="0" goto :prop_fail
powershell -NoProfile -Command "$lines = Get-Content -LiteralPath $env:OUT_PROP -Encoding UTF8; $rows = @(); for ($i = 0; $i -lt $lines.Count; $i++) { $cur = $lines[$i]; if ($cur -match ' -> ' -and $cur -match '\$\{') { if ($cur -match '^\[INFO\]\s+\S+ -> ' -and $i -gt 0 -and $lines[$i - 1] -match '\.{3,}\s*$') { $cur = $lines[$i - 1] + ' ' + $cur }; $rows += (($cur -replace '\[INFO\]\s*', ' ' -replace '\s*\.{2,}\s*', '  ').Trim()) } }; $rows = $rows | Sort-Object -Unique; if ($rows) { $rows } else { '(none)' }"
goto :prop_done
:prop_fail
echo   [错误] 属性检查执行失败（退出码 !RC2!），ERROR 摘要：
powershell -NoProfile -Command "Get-Content -LiteralPath $env:OUT_PROP -Encoding UTF8 | Where-Object { $_ -match '^\[ERROR\]' } | Select-Object -First 20"
echo   完整日志：!OUT_PROP!
:prop_done

if "!RC1!"=="0" del "!OUT_DEP!" >nul 2>nul
if "!RC2!"=="0" del "!OUT_PROP!" >nul 2>nul

echo.
echo ==============================================================
if not "!RC1!!RC2!"=="00" (
    echo   检查过程中有命令返回错误，请查看上方错误摘要。
) else (
    echo   检查完成：以上即为有新正式版本的依赖及根 pom 版本属性。
)
echo ==============================================================
pause
endlocal
