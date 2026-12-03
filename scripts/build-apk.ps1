<#
.SYNOPSIS
    MihomoTurbo 手机版统一构建脚本：Go 核心单测 -> JNI 核心编译 -> Android APK 打包。
.DESCRIPTION
    默认执行 Go 静态检查与单元测试、编译 arm64-v8a libmihomocore.so 并打包 arm64-v8a Release APK。
    指定 -DebugEmulator 时编译 x86_64 核心并打包 x86_64 Debug APK 供本地模拟器安装联调。
#>
[CmdletBinding()]
param(
    [switch]$DebugEmulator,

    [switch]$SkipGoTest,

    [switch]$SkipCoreBuild,

    [switch]$RunAndroidChecks,

    [string]$Abi = "",

    [string]$NdkPath = "",

    [string]$VersionName = "",

    [int]$VersionCode = 0
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$coreDir = Join-Path $repoRoot "core"
$androidDir = Join-Path $repoRoot "android"
$buildCoreScript = Join-Path $PSScriptRoot "build-core.ps1"

function Resolve-JavaHome {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
        return $env:JAVA_HOME
    }
    $studioJbr = "C:\Program Files\Android\Android Studio\jbr"
    if (Test-Path (Join-Path $studioJbr "bin\java.exe")) {
        return $studioJbr
    }
    $javaCmd = @(Get-Command java.exe -ErrorAction SilentlyContinue)
    if ($javaCmd.Count -gt 0) {
        return Split-Path -Parent (Split-Path -Parent $javaCmd[0].Source)
    }
    throw "未找到 JDK 17/21，请安装 Android Studio 或配置 JAVA_HOME。"
}

$targetAbi = if ($Abi) {
    $Abi
} elseif ($DebugEmulator) {
    "x86_64"
} else {
    "arm64-v8a"
}

$buildVariant = if ($DebugEmulator) { "debug" } else { "release" }
$gradleTask = if ($DebugEmulator) { "assembleDebug" } else { "assembleRelease" }

Write-Host "============================================================"
Write-Host "MihomoTurbo Android 统一构建"
$versionSummary = if ($VersionName) {
    if ($VersionCode -gt 0) { "v$($VersionName.TrimStart('v','V')) (code=$VersionCode)" } else { "v$($VersionName.TrimStart('v','V'))" }
} else {
    "默认（读取 version.properties）"
}
Write-Host "模式: $buildVariant | 目标 ABI: $targetAbi | 版本: $versionSummary"
Write-Host "============================================================"

# 1. Go 核心静态检查与单元测试
if (-not $SkipGoTest) {
    Write-Host "[1/3] 运行 Go 核心静态检查与单元测试..."
    $prevCgo = $env:CGO_ENABLED
    try {
        $env:CGO_ENABLED = "0"
        Push-Location $coreDir
        try {
            & go vet -tags with_gvisor ./...
            if ($LASTEXITCODE -ne 0) {
                throw "go vet 检查失败，退出码 $LASTEXITCODE"
            }
            & go test -tags with_gvisor -count=1 ./...
            if ($LASTEXITCODE -ne 0) {
                throw "go test 单元测试失败，退出码 $LASTEXITCODE"
            }
        } finally {
            Pop-Location
        }
    } finally {
        if ($null -eq $prevCgo) {
            Remove-Item Env:CGO_ENABLED -ErrorAction SilentlyContinue
        } else {
            $env:CGO_ENABLED = $prevCgo
        }
    }
} else {
    Write-Host "[1/3] 已跳过 Go 核心单元测试 (-SkipGoTest)"
}

# 2. 交叉编译 JNI 核心库
if (-not $SkipCoreBuild) {
    Write-Host "[2/3] 编译 Android JNI 核心库 ($targetAbi)..."
    $coreArgs = @{ Abi = $targetAbi }
    if ($NdkPath) { $coreArgs["NdkPath"] = $NdkPath }
    & $buildCoreScript @coreArgs
    if ($LASTEXITCODE -ne 0) {
        throw "build-core.ps1 执行失败，退出码 $LASTEXITCODE"
    }
} else {
    Write-Host "[2/3] 已跳过 JNI 核心库编译 (-SkipCoreBuild)"
}

# 3. Gradle 打包与体积汇总
Write-Host "[3/3] 执行 Gradle 构建 ($gradleTask, -PabiFilter=$targetAbi)..."
$javaHome = Resolve-JavaHome
$gradlew = Join-Path $androidDir "gradlew.bat"
if (-not (Test-Path $gradlew)) {
    throw "未找到 Gradle Wrapper: $gradlew"
}

$prevJavaHome = $env:JAVA_HOME
try {
    $env:JAVA_HOME = $javaHome
    Push-Location $androidDir
    try {
        $tasks = New-Object System.Collections.Generic.List[string]
        if ($RunAndroidChecks) {
            $tasks.Add("testDebugUnitTest")
            $tasks.Add("lintDebug")
        }
        $tasks.Add($gradleTask)
        $tasks.Add("-PabiFilter=$targetAbi")
        if ($VersionName) {
            $cleanVer = $VersionName.Trim().TrimStart('v', 'V')
            $tasks.Add("-PappVersionName=$cleanVer")
        }
        if ($VersionCode -gt 0) {
            $tasks.Add("-PappVersionCode=$VersionCode")
        }

        & $gradlew @tasks
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle 构建失败，退出码 $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
} finally {
    if ($null -eq $prevJavaHome) {
        Remove-Item Env:JAVA_HOME -ErrorAction SilentlyContinue
    } else {
        $env:JAVA_HOME = $prevJavaHome
    }
}

$apkDir = Join-Path $androidDir "app\build\outputs\apk\$buildVariant"
$apkFiles = @(Get-ChildItem -Path $apkDir -Filter "*.apk" -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending)
if ($apkFiles.Count -eq 0) {
    throw "未在输出目录找到 APK 产物: $apkDir"
}

Write-Host ""
Write-Host "============================================================"
Write-Host "构建成功 - APK 产物报告"
Write-Host "============================================================"
foreach ($apk in $apkFiles) {
    $sizeMB = [Math]::Round($apk.Length / 1MB, 2)
    Write-Host ("产物路径: {0}" -f $apk.FullName)
    Write-Host ("目标架构: {0} ({1})" -f $targetAbi, $buildVariant)
    Write-Host ("文件体积: {0:N2} MB ({1:N0} bytes)" -f $sizeMB, $apk.Length)
}
Write-Host "============================================================"
