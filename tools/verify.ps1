#requires -Version 7.0
[CmdletBinding()]
param([switch]$Offline, [switch]$Clean, [switch]$IsolatedReplay, [string]$GradlePath)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$project = Join-Path $root 'MtZhuzhanHelper'
$previousJava = $env:JAVA_HOME
$previousSdk = $env:ANDROID_HOME
$previousPreference = $env:SPECIFY_FEATURE_NO_PERSIST
Push-Location $root
try {
    $env:SPECIFY_FEATURE_NO_PERSIST = '1'
    & pwsh -NoProfile -File .\.specify\scripts\powershell\check-prerequisites.ps1 -RequireSpec -RequireTasks -IncludeTasks -Json
    if ($LASTEXITCODE -ne 0) { throw 'Spec Kit 需求、方案或任务不完整。' }
    if (!$env:JAVA_HOME -and $env:LOCALAPPDATA) {
        $jdk = Get-ChildItem "$env:LOCALAPPDATA\Android\jdk\jdk-17*" -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
    }
    if (!$env:ANDROID_HOME -and $env:LOCALAPPDATA -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk")) {
        $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
    }
    $gradle = if ($IsWindows) { Join-Path $project 'gradlew.bat' } else { Join-Path $project 'gradlew' }
    if ($GradlePath) { $gradle = (Resolve-Path -LiteralPath $GradlePath).Path }
    $options = @('-p', $project, '--console', 'plain')
    if ($Offline) { $options += '--offline' }
    if ($Clean) { $options += 'clean' }
    if ($IsolatedReplay) { $options += '-PisolatedReplay' }
    & $gradle @options testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest
    if ($LASTEXITCODE -ne 0) { throw 'Android 构建、测试或 Lint 失败。' }

    $reports = Get-ChildItem "$project/app/build/test-results/testDebugUnitTest/TEST-*.xml" -File
    if (!$reports) { throw '未生成 JVM 测试报告。' }
    foreach ($report in $reports) {
        $suite = ([xml](Get-Content -Raw $report.FullName)).testsuite
        Write-Host "$($suite.name)  共 $($suite.tests) 项，跳过 $($suite.skipped)，失败 $($suite.failures)"
    }
    if ($IsWindows -and (Test-Path -LiteralPath (Join-Path $root '截图/助战/助战页-1.png'))) {
        & powershell.exe -NoProfile -File .\auto_zhuzhan.ps1 -TestOffline
        if ($LASTEXITCODE -ne 0) { throw 'Windows OCR 离线自检未通过。' }
    } else {
        Write-Warning '缺少本地截图或 Windows OCR 环境，跳过旧脚本回放。'
    }
    Get-FileHash "$project/app/build/outputs/apk/debug/app-debug.apk" | Format-List
} finally {
    $env:JAVA_HOME = $previousJava
    $env:ANDROID_HOME = $previousSdk
    $env:SPECIFY_FEATURE_NO_PERSIST = $previousPreference
    Pop-Location
}
