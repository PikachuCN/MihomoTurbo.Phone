<#
.SYNOPSIS
    交叉编译 MihomoTurbo 内嵌 Go 核心为 Android JNI 共享库 (libmihomocore.so)。
.DESCRIPTION
    自动定位本机 Android NDK Clang 工具链，启用 CGO_ENABLED=1 GOOS=android 与
    -buildmode=c-shared -tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp" -trimpath、
    Android 重定位压缩 (-Wl,--pack-dyn-relocs=android) 及 16KB 页对齐链接标志，
    输出至 android/app/src/main/jniLibs/<abi>/libmihomocore.so。
#>
[CmdletBinding()]
param(
    [ValidateSet("arm64-v8a", "x86_64", "all")]
    [string]$Abi = "arm64-v8a",

    [string]$NdkPath = "",

    [string]$TargetPkg = "./cmd/androidlib",

    [int]$ApiLevel = 26
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$coreDir = Join-Path $repoRoot "core"
$androidDir = Join-Path $repoRoot "android"
$jniLibsRoot = Join-Path $androidDir "app\src\main\jniLibs"

function Resolve-AndroidSdkDir {
    $candidates = New-Object System.Collections.Generic.List[string]

    $localProps = Join-Path $androidDir "local.properties"
    if (Test-Path $localProps) {
        foreach ($line in Get-Content $localProps) {
            if ($line -match '^\s*sdk\.dir\s*=\s*(.+)$') {
                $raw = $Matches[1].Trim()
                $unescaped = $raw -replace '\\\\', '\' -replace '\\:', ':'
                if ($unescaped) { $candidates.Add($unescaped) }
            }
        }
    }

    if ($env:ANDROID_HOME) { $candidates.Add($env:ANDROID_HOME) }
    if ($env:ANDROID_SDK_ROOT) { $candidates.Add($env:ANDROID_SDK_ROOT) }
    if ($env:LOCALAPPDATA) { $candidates.Add((Join-Path $env:LOCALAPPDATA "Android\Sdk")) }

    foreach ($dir in $candidates) {
        if ($dir -and (Test-Path $dir)) {
            return $dir
        }
    }
    return $null
}

function Resolve-AndroidNdkDir {
    param([string]$ExplicitPath)

    $directCandidates = New-Object System.Collections.Generic.List[string]
    if ($ExplicitPath) { $directCandidates.Add($ExplicitPath) }
    if ($env:ANDROID_NDK_HOME) { $directCandidates.Add($env:ANDROID_NDK_HOME) }
    if ($env:ANDROID_NDK_ROOT) { $directCandidates.Add($env:ANDROID_NDK_ROOT) }

    foreach ($c in $directCandidates) {
        if ($c -and (Test-Path (Join-Path $c "toolchains\llvm\prebuilt\windows-x86_64\bin"))) {
            return $c
        }
    }

    $sdkDir = Resolve-AndroidSdkDir
    if ($sdkDir) {
        $ndkParent = Join-Path $sdkDir "ndk"
        if (Test-Path $ndkParent) {
            $versions = @(Get-ChildItem -Path $ndkParent -Directory | Where-Object {
                Test-Path (Join-Path $_.FullName "toolchains\llvm\prebuilt\windows-x86_64\bin")
            } | Sort-Object -Descending -Property {
                try { [version]$_.Name } catch { [version]"0.0.0" }
            })
            if ($versions.Count -gt 0) {
                return $versions[0].FullName
            }
        }
        $ndkBundle = Join-Path $sdkDir "ndk-bundle"
        if (Test-Path (Join-Path $ndkBundle "toolchains\llvm\prebuilt\windows-x86_64\bin")) {
            return $ndkBundle
        }
    }

    throw "未找到可用的 Android NDK。请安装 NDK r27c+ 至 Android SDK 的 ndk/ 目录，或通过 -NdkPath / ANDROID_NDK_HOME 指定路径。"
}

function Build-CoreForAbi {
    param(
        [string]$TargetAbi,
        [string]$ToolchainBin
    )

    switch ($TargetAbi) {
        "arm64-v8a" {
            $goArch = "arm64"
            $ccName = "aarch64-linux-android$ApiLevel-clang.cmd"
            $cxxName = "aarch64-linux-android$ApiLevel-clang++.cmd"
        }
        "x86_64" {
            $goArch = "amd64"
            $ccName = "x86_64-linux-android$ApiLevel-clang.cmd"
            $cxxName = "x86_64-linux-android$ApiLevel-clang++.cmd"
        }
        default {
            throw "不支持的目标 ABI: $TargetAbi"
        }
    }

    $ccPath = Join-Path $ToolchainBin $ccName
    $cxxPath = Join-Path $ToolchainBin $cxxName
    if (-not (Test-Path $ccPath)) {
        throw "未找到 NDK Clang 编译器: $ccPath"
    }

    $outDir = Join-Path $jniLibsRoot $TargetAbi
    New-Item -ItemType Directory -Force -Path $outDir | Out-Null
    $outSo = Join-Path $outDir "libmihomocore.so"
    $outHeader = Join-Path $outDir "libmihomocore.h"

    Write-Host "[build-core] 开始编译 ABI=$TargetAbi (GOARCH=$goArch, API=$ApiLevel)..."
    Write-Host "[build-core] CC=$ccPath"

    $savedEnv = @{
        CGO_ENABLED = $env:CGO_ENABLED
        GOOS        = $env:GOOS
        GOARCH      = $env:GOARCH
        CC          = $env:CC
        CXX         = $env:CXX
        CGO_LDFLAGS = $env:CGO_LDFLAGS
    }

    try {
        $env:CGO_ENABLED = "1"
        $env:GOOS = "android"
        $env:GOARCH = $goArch
        $env:CC = $ccPath
        $env:CXX = $cxxPath
        # 强制 16KB 内存页对齐（Android 15/16）并启用 Android 动态重定位压缩（API 23+ 兼容）
        $env:CGO_LDFLAGS = "-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,--pack-dyn-relocs=android"

        Push-Location $coreDir
        try {
            & go build `
                -buildmode=c-shared `
                -tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp" `
                -trimpath `
                "-ldflags=-s -w -buildid= -extldflags=-Wl,-z,max-page-size=16384" `
                -o $outSo `
                $TargetPkg
            if ($LASTEXITCODE -ne 0) {
                throw "go build 编译 $TargetAbi 失败，退出码 $LASTEXITCODE"
            }
        } finally {
            Pop-Location
        }
    } finally {
        foreach ($key in $savedEnv.Keys) {
            if ($null -eq $savedEnv[$key]) {
                Remove-Item "Env:$key" -ErrorAction SilentlyContinue
            } else {
                Set-Item "Env:$key" $savedEnv[$key]
            }
        }
    }

    # 清理 c-shared 附带生成的头文件，保持 jniLibs 目录仅包含 .so 产物
    if (Test-Path $outHeader) {
        Remove-Item -Force $outHeader
    }

    if (-not (Test-Path $outSo)) {
        throw "未生成预期产物: $outSo"
    }

    $sizeBytes = (Get-Item $outSo).Length
    $sizeMB = [Math]::Round($sizeBytes / 1MB, 2)
    Write-Host "[build-core] 编译完成: $outSo ($sizeMB MB / $sizeBytes bytes)"

    # 若 NDK 提供 llvm-readelf，自动校验 ELF LOAD 段 16KB (0x4000) 对齐
    $readelf = Join-Path $ToolchainBin "llvm-readelf.exe"
    if (Test-Path $readelf) {
        $loadLines = @(& $readelf -l $outSo 2>$null | Select-String -Pattern '^\s*LOAD\s+')
        $has16K = $false
        foreach ($line in $loadLines) {
            if ($line.Line -match '0x4000\s*$') {
                $has16K = $true
            }
        }
        if ($loadLines.Count -gt 0 -and $has16K) {
            Write-Host "[build-core] ELF 16KB 页对齐校验通过 (Align=0x4000)"
        } else {
            Write-Warning "[build-core] 未在 LOAD 段末尾检测到 0x4000 对齐，请人工复核 llvm-readelf 输出。"
        }
    }
}

if (-not (Test-Path (Join-Path $coreDir "go.mod"))) {
    throw "未找到 Go 核心模块: $(Join-Path $coreDir 'go.mod')"
}

$targetRel = $TargetPkg -replace '^\.[\\/]', ''
if (-not (Test-Path (Join-Path $coreDir $targetRel))) {
    throw "未找到 JNI 编译入口目录: $(Join-Path $coreDir $targetRel)"
}

$resolvedNdk = Resolve-AndroidNdkDir -ExplicitPath $NdkPath
$toolchainBin = Join-Path $resolvedNdk "toolchains\llvm\prebuilt\windows-x86_64\bin"
Write-Host "[build-core] 使用 Android NDK: $resolvedNdk"

$abis = if ($Abi -eq "all") { @("arm64-v8a", "x86_64") } else { @($Abi) }
foreach ($item in $abis) {
    Build-CoreForAbi -TargetAbi $item -ToolchainBin $toolchainBin
}
